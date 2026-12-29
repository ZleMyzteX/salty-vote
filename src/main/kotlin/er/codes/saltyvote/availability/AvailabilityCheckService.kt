package er.codes.saltyvote.availability

import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.jooq.tables.records.VoteOptionAvailabilityRecord
import er.codes.saltyvote.jooq.tables.references.VOTES
import er.codes.saltyvote.jooq.tables.references.VOTE_OPTIONS
import er.codes.saltyvote.jooq.tables.references.VOTE_OPTION_AVAILABILITY
import er.codes.saltyvote.vote.model.getAirbnbLink
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jooq.DSLContext
import org.springframework.stereotype.Service
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock
import kotlin.random.Random

/** Outcome of [AvailabilityCheckService.checkNow] */
sealed interface InstantCheck {
    data class Answered(
        val result: AvailabilityResult,
    ) : InstantCheck

    /** The site is paused or a limit is reached, waiting does not help */
    data object Refused : InstantCheck

    /**
     * Try again after waiting.
     *
     * @param released counted down when the running check has ended, also if it failed
     * @param atMost how long to wait; null if only [released] ends the wait
     */
    class Busy(
        val released: CountDownLatch,
        val atMost: Duration?,
    ) : InstantCheck
}

/**
 * Checks the listings of all open votes about once a day, one at a time and at irregular intervals, so that the
 * websites see little and unobtrusive traffic. The vote's vacation dates play no role.
 *
 * [checkNow] checks a single link outside that schedule, the moment someone enters it. Both share the pauses, never
 * request the same site at the same time, and an instant check restarts the gap.
 *
 * The gap between two checks and the pause after a block are kept in memory and derived from the stored rows after a
 * restart:
 * - The gap from the latest `checked_at`. It therefore survives when a link changes, even though the status is reset.
 * - The pause from a marker in `detail` that names the site and the end. While a pause lasts, every run makes sure
 *   that some row of the site carries it, whatever happens to the option that was blocked.
 *
 * Remaining holes, all of which need a restart:
 * - A pause is forgotten if no row of the site is left, or if the only row with the marker is deleted less than a
 *   minute before. Only options that are new or get a new link after that are affected, the others were postponed.
 *   The same goes for a block found by an instant check while the site has no row: only memory knows it until a run of
 *   the job finds the first row.
 * - The gap can be shorter if the row checked last was deleted or took over the result of another option, or if an
 *   instant check was the last one and no option has its target.
 * - The spacing and the hourly number of instant checks start anew.
 *
 * Thread-safe: [lock] protects all state and every transaction that writes. It is never held during a request to a
 * website or while waiting for another check; [running] keeps the site reserved meanwhile. To rule out deadlocks, the
 * lock is always taken before a database connection. So no method may be called within a transaction.
 */
@Service
class AvailabilityCheckService(
    private val dsl: DSLContext,
    private val checkers: AvailabilityCheckers,
    private val random: Random,
    private val recentResults: RecentResults,
    private val clock: Clock = Clock.systemUTC(),
) {
    private val log = KotlinLogging.logger { }

    private val lock = ReentrantLock()

    private var restored = false

    /** No check before this time; null if there never was one */
    private var gapEndsAt: Instant? = null
    private val pauses = mutableMapOf<String, Pause>()
    private var capacityWarnedAt: Instant? = null

    /** The check in progress by site, of the job or an instant one */
    private val running = mutableMapOf<String, RunningCheck>()

    /** The end of the last check by site, of the job or an instant one */
    private val lastEnds = mutableMapOf<String, Instant>()

    /** The start of the instant checks of the last hour by site */
    private val instantStarts = mutableMapOf<String, ArrayDeque<Instant>>()

    private class RunningCheck(
        val target: AvailabilityTarget,
        val startedAt: Instant,
    ) {
        val ended = CountDownLatch(1)
    }

    private data class Pause(
        val until: Instant,
        /** Stored in `detail` */
        val marker: String,
    )

    private val VoteOptionAvailabilityRecord.key get() = site!! to target!!

    /**
     * Brings the rows in line with the options, then checks the most overdue target if the time has come.
     */
    fun checkNext(now: Instant = clock.instant()) {
        if (checkers.enabled.isEmpty()) return

        // The scheduler's only thread must not wait. If an instant check is using the lock, the next run is soon enough
        if (!lock.tryLock()) return
        val check =
            try {
                val time = now.storable()
                dsl.transactionResult { config -> synchronizeRows(config.dsl(), time) }?.let { start(it, time) }
            } finally {
                lock.unlock()
            }
        check?.let(::run)
    }

    /**
     * A result of the last hour for the target, from memory or any option. Does not send a request.
     */
    fun findRecent(target: AvailabilityTarget): AvailabilityResult? {
        val now = clock.instant()
        recentResults.find(target, now)?.let { return it }
        return dsl
            .selectFrom(VOTE_OPTION_AVAILABILITY)
            .where(VOTE_OPTION_AVAILABILITY.SITE.eq(target.checker.site))
            .and(VOTE_OPTION_AVAILABILITY.TARGET.eq(target.target))
            .and(VOTE_OPTION_AVAILABILITY.STATUS.isNotNull)
            .and(VOTE_OPTION_AVAILABILITY.CHECKED_AT.ge((now - RecentResults.MAX_AGE).toUtc()))
            .orderBy(VOTE_OPTION_AVAILABILITY.CHECKED_AT.desc())
            .limit(1)
            .fetchOne()
            ?.toResult()
            // So that an option saved with this link shows it at once
            ?.also { recentResults.put(it, now) }
    }

    /**
     * Until when a site must be left alone after a block, for everything else that sends requests to it. Applies even
     * if the check is switched off: the block is the website's, not the feature's.
     *
     * @return null if there is no pause
     */
    fun pausedUntil(site: String): Instant? =
        lock.withLock {
            // Scrapes are retried right after a restart, before the first run of the job
            if (!restored) restoreAfterRestart(dsl.selectFrom(VOTE_OPTION_AVAILABILITY).fetch())
            pauses[site]?.until?.takeIf { it > clock.instant() }
        }

    /**
     * Starts a pause because another request to the site was blocked, for example a scrape. A pause that already lasts
     * longer stays.
     *
     * @return the end of the pause
     */
    fun reportBlock(
        site: String,
        blocked: CheckResult.Blocked,
    ): Instant =
        lock.withLock {
            val pause = startPause(site, blocked, clock.instant().storable())
            // In memory it already applies, and the next run of the job stores what is missing
            runCatching {
                dsl.transaction { config ->
                    val rows =
                        config
                            .dsl()
                            .selectFrom(VOTE_OPTION_AVAILABILITY)
                            .where(VOTE_OPTION_AVAILABILITY.SITE.eq(site))
                            .fetch()
                    applyPause(site, rows)
                    rows.forEach { it.store() }
                }
            }.onFailure { log.error(it) { "Could not store the pause of $site" } }
            pause.until
        }

    /**
     * Checks the target now if the site allows it. Never waits for another check, but tells the caller to do so.
     *
     * @param maxLockWait how long to wait for a transaction of another check; without success the check is refused
     */
    fun checkNow(
        target: AvailabilityTarget,
        maxLockWait: Duration,
    ): InstantCheck {
        // Without the lock, so that a result just found does not have to wait until it is stored
        recentResults.find(target, clock.instant())?.let { return InstantCheck.Answered(it) }

        if (!lock.tryLock(maxLockWait.toNanos(), TimeUnit.NANOSECONDS)) return InstantCheck.Refused
        val check =
            try {
                val now = clock.instant().storable()
                refusalOrAnswer(target, now)?.let { return it }
                instantStarts.getOrPut(target.checker.site) { ArrayDeque() }.addLast(now)
                start(target, now)
            } finally {
                lock.unlock()
            }
        return InstantCheck.Answered(run(check))
    }

    /** @return null if an instant check may start now */
    private fun refusalOrAnswer(
        target: AvailabilityTarget,
        now: Instant,
    ): InstantCheck? {
        val site = target.checker.site
        // May have arrived while waiting for the lock
        recentResults.find(target, now)?.let { return InstantCheck.Answered(it) }

        // Someone can enter a link before the first run of the job
        if (!restored) restoreAfterRestart(dsl.selectFrom(VOTE_OPTION_AVAILABILITY).fetch())
        pauses.values.removeIf { it.until <= now }
        if (site in pauses) return InstantCheck.Refused

        val current = running[site]
        if (current?.target == target) return InstantCheck.Busy(current.ended, atMost = null)

        val starts = instantStarts[site]
        starts?.removeIf { it <= now - INSTANT_LIMIT_PERIOD }
        if (starts != null && starts.size >= INSTANT_LIMIT) {
            log.warn { "No instant check of ${target.target}: there were already $INSTANT_LIMIT for $site in an hour" }
            return InstantCheck.Refused
        }
        if (current != null) return InstantCheck.Busy(current.ended, atMost = null)

        val spacingEnd = lastEnds[site]?.plus(INSTANT_SPACING) ?: return null
        if (now >= spacingEnd) return null
        return InstantCheck.Busy(CountDownLatch(1), atMost = Duration.between(now, spacingEnd))
    }

    /** Reserves the site. Requires the lock; [run] has to follow without it */
    private fun start(
        target: AvailabilityTarget,
        now: Instant,
    ): RunningCheck {
        // Set before the request, so that the gap holds whatever happens to the result. Never shortens a longer gap
        val gapEnd = now + randomBetween(MIN_GAP, MAX_GAP)
        gapEndsAt = maxOf(gapEnd, gapEndsAt ?: gapEnd)
        return RunningCheck(target, now).also { running[target.checker.site] = it }
    }

    /**
     * Sends the request, outside of the lock and any transaction: a slow website must block neither other callers nor
     * a database connection.
     */
    private fun run(check: RunningCheck): AvailabilityResult {
        val (checker, target) = check.target
        val requestedAt = clock.instant()
        val answer =
            runCatching { checker.check(target) }.getOrElse {
                if (it is InterruptedException) Thread.currentThread().interrupt()
                log.error(it) { "The ${checker.site} checker failed for $target" }
                CheckResult.Checked(AvailabilityStatus.UNREACHABLE, "checker failed: $it")
            }
        val took = Duration.between(requestedAt, clock.instant()).coerceAtLeast(Duration.ZERO)

        return lock.withLock {
            val result =
                try {
                    evaluate(check, answer).also { recentResults.put(it, check.startedAt) }
                } finally {
                    lastEnds[checker.site] = check.startedAt + took
                    running.remove(checker.site)
                    check.ended.countDown()
                }
            // Whoever waits for the answer gets it anyway. The next run of the job makes up for what is missing
            runCatching { dsl.transaction { config -> store(config.dsl(), check, result) } }
                .onFailure { log.error(it) { "Could not store the result for $target" } }
            result
        }
    }

    /** Turns the answer into what is stored. A block starts the pause, even if storing it should fail */
    private fun evaluate(
        check: RunningCheck,
        answer: CheckResult,
    ): AvailabilityResult {
        val (checker, target) = check.target
        val now = check.startedAt
        return when (answer) {
            is CheckResult.Checked -> {
                log.info { "Checked $target: ${answer.status} (${answer.detail}), ${answer.price}" }
                AvailabilityResult(
                    site = checker.site,
                    target = target,
                    status = answer.status,
                    detail = answer.detail?.let(::storable),
                    price = answer.price?.let { storable(it, target) },
                    checkedAt = now,
                    nextCheckAt = now + randomBetween(MIN_INTERVAL, MAX_INTERVAL),
                )
            }

            is CheckResult.Blocked -> {
                val pause = startPause(checker.site, answer, now)
                AvailabilityResult(
                    site = checker.site,
                    target = target,
                    status = AvailabilityStatus.UNREACHABLE,
                    detail = pause.marker,
                    price = null,
                    checkedAt = now,
                    nextCheckAt = pause.until,
                )
            }
        }
    }

    /**
     * @return what to check now, null if nothing is due yet
     */
    private fun synchronizeRows(
        tx: DSLContext,
        now: Instant,
    ): AvailabilityTarget? {
        val rows = tx.selectFrom(VOTE_OPTION_AVAILABILITY).fetch().associateByTo(mutableMapOf()) { it.voteOptionId!! }
        restoreAfterRestart(rows.values)
        pauses.values.removeIf { it.until <= now }

        val active = activeRows(tx, rows, now)
        reuseResults(active, rows.values, now)
        keepPausesStored(rows.values)
        // Writes only the rows that are new or changed. If an option was deleted just now, this run fails as a whole
        // and the next one, a minute later, no longer sees it
        rows.values.forEach { it.store() }

        warnIfOverCapacity(active, now)

        if (gapEndsAt?.let { now < it } == true) return null
        return active
            .filter { it.nextCheckAt!!.toInstant() <= now && it.site !in pauses && it.site !in running }
            .minByOrNull { it.nextCheckAt!!.toInstant() }
            ?.let { row -> AvailabilityTarget(checkers.enabled.first { it.site == row.site }, row.target!!) }
    }

    private fun restoreAfterRestart(rows: Collection<VoteOptionAvailabilityRecord>) {
        if (restored) return
        gapEndsAt = rows.mapNotNull { it.checkedAt?.toInstant() }.maxOrNull()?.plus(randomBetween(MIN_GAP, MAX_GAP))
        rows.mapNotNull { it.detail }.forEach { detail ->
            val (until, site) = PAUSE_MARKER.find(detail)?.destructured ?: return@forEach
            val end = runCatching { Instant.parse(until) }.getOrNull() ?: return@forEach
            if (pauses[site]?.let { it.until >= end } != true) pauses[site] = Pause(end, detail)
        }
        restored = true
    }

    /**
     * Creates, resets and drops rows. The rows of done votes and disabled sites stay as they are: they are not
     * checked, and continue where they stopped once the vote is reopened or the site is switched on again.
     *
     * @return the rows to check, each with the current target of its option
     */
    private fun activeRows(
        tx: DSLContext,
        rows: MutableMap<Long, VoteOptionAvailabilityRecord>,
        now: Instant,
    ): List<VoteOptionAvailabilityRecord> {
        val enabledSites = checkers.enabled.map { it.site }.toSet()
        return tx
            .select(VOTE_OPTIONS.asterisk())
            .from(VOTE_OPTIONS)
            .join(VOTES)
            .on(VOTES.ID.eq(VOTE_OPTIONS.VOTE_ID))
            .where(VOTES.DONE.isFalse)
            .orderBy(VOTE_OPTIONS.ID)
            .fetchInto(VoteOptions::class.java)
            .mapNotNull { option ->
                val optionId = option.id!!
                val existing = rows[optionId]
                val target = targetOf(option, now)
                if (target == null) {
                    if (existing != null && existing.site in enabledSites) {
                        existing.delete()
                        rows.remove(optionId)
                    }
                    return@mapNotNull null
                }

                val row =
                    existing ?: tx
                        .newRecord(VOTE_OPTION_AVAILABILITY)
                        .also {
                            it.voteOptionId = optionId
                            rows[optionId] = it
                        }
                if (row.site != target.checker.site || row.target != target.target) {
                    row.site = target.checker.site
                    row.target = target.target
                    row.setResult(null)
                    // checkedAt stays, see the class comment
                    val firstCheck = now + randomBetween(MIN_FIRST_DELAY, MAX_FIRST_DELAY)
                    row.nextCheckAt = maxOf(firstCheck, pauses[row.site]?.until ?: firstCheck).toUtc()
                }
                row
            }
    }

    /**
     * Gives options without a current result the one of another option with the same target, so that a target is not
     * requested again just because it was added, or its vote reopened, at another time of the day. The same goes for a
     * result that no option has yet, from the instant check of a link that was saved after it.
     */
    private fun reuseResults(
        active: List<VoteOptionAvailabilityRecord>,
        rows: Collection<VoteOptionAvailabilityRecord>,
        now: Instant,
    ) {
        val latest =
            rows
                .filter { it.nextCheckAt!!.toInstant() > now }
                .mapNotNull { it.toResult() }
                .plus(recentResults.allForOptions(now))
                .groupBy { it.site to it.target }
                .mapValues { (_, sameTarget) -> sameTarget.maxBy { it.checkedAt } }

        active.forEach { row ->
            val source = latest[row.key] ?: return@forEach
            val isCurrent = row.status != null && row.checkedAt?.toInstant()?.isBefore(source.checkedAt) == false
            if (isCurrent) return@forEach
            row.setResult(source)
            row.checkedAt = source.checkedAt.toUtc()
            // The site may have blocked us after the check
            row.nextCheckAt = maxOf(source.nextCheckAt, pauses[row.site]?.until ?: source.nextCheckAt).toUtc()
        }
    }

    private fun keepPausesStored(rows: Collection<VoteOptionAvailabilityRecord>) =
        pauses.forEach { (site, pause) ->
            if (rows.none { it.detail == pause.marker }) rows.find { it.site == site }?.detail = pause.marker
        }

    private fun store(
        tx: DSLContext,
        check: RunningCheck,
        result: AvailabilityResult,
    ) {
        val now = check.startedAt
        val rows = tx.selectFrom(VOTE_OPTION_AVAILABILITY).where(VOTE_OPTION_AVAILABILITY.SITE.eq(result.site)).fetch()
        val sameTarget = rows.filter { it.target == result.target }
        // Read again: links may have changed while the website was answering
        val options =
            tx
                .selectFrom(VOTE_OPTIONS)
                .where(VOTE_OPTIONS.ID.`in`(sameTarget.map { it.voteOptionId }))
                .fetchInto(VoteOptions::class.java)
                .associateBy { it.id }

        sameTarget.forEach { row ->
            val stillMeant = options[row.voteOptionId]?.let { targetOf(it, now) } == check.target
            row.setResult(result.takeIf { stillMeant })
            // Without the result, the time is still needed to keep the gap after a restart
            row.checkedAt = now.toUtc()
            // The others stay due, in case their link changes back before the next run
            if (stillMeant) row.nextCheckAt = result.nextCheckAt.toUtc()
        }
        applyPause(result.site, rows)
        rows.forEach { it.store() }
    }

    /** Postpones the checks of a paused site and makes sure that the pause survives a restart */
    private fun applyPause(
        site: String,
        rows: Collection<VoteOptionAvailabilityRecord>,
    ) {
        pauses[site]?.let { pause ->
            rows
                .filter { it.nextCheckAt!!.toInstant() < pause.until }
                .forEach { it.nextCheckAt = pause.until.toUtc() }
        }
        keepPausesStored(rows)
    }

    /** Requires the lock. A check and a scrape can be blocked at the same time; the longer pause counts */
    private fun startPause(
        site: String,
        blocked: CheckResult.Blocked,
        now: Instant,
    ): Pause {
        val new = pauseAfter(blocked, site, now)
        val pause = pauses[site]?.takeIf { it.until > new.until } ?: new
        log.warn { "Blocked by $site, no requests there until ${pause.until}: ${blocked.detail}" }
        pauses[site] = pause
        return pause
    }

    private fun pauseAfter(
        blocked: CheckResult.Blocked,
        site: String,
        now: Instant,
    ): Pause {
        val pause = randomBetween(MIN_PAUSE, MAX_PAUSE)
        // The limit only keeps an absurd value from overflowing the timestamp
        val requested = blocked.retryAfter?.coerceAtMost(MAX_RETRY_AFTER) ?: Duration.ZERO
        val until = now + maxOf(pause, requested)
        return Pause(until, "blocked until $until by $site: ${storable(blocked.detail)}")
    }

    private fun warnIfOverCapacity(
        active: List<VoteOptionAvailabilityRecord>,
        now: Instant,
    ) {
        val targets = active.distinctBy { it.key }.size
        if (targets <= DAILY_CAPACITY) return
        if (capacityWarnedAt?.let { now < it + CAPACITY_WARNING_INTERVAL } == true) return
        capacityWarnedAt = now
        log.warn { "$targets listings to check, but only about $DAILY_CAPACITY fit into a day: checks will be late" }
    }

    private fun targetOf(
        option: VoteOptions,
        now: Instant,
    ): AvailabilityTarget? =
        option.getAirbnbLink()?.let { checkers.targetOf(it, LocalDate.ofInstant(now, ZoneOffset.UTC)) }

    private fun randomBetween(
        min: Duration,
        max: Duration,
    ): Duration = Duration.ofSeconds(random.nextLong(min.seconds, max.seconds + 1))

    private fun Instant.toUtc(): OffsetDateTime = atOffset(ZoneOffset.UTC)

    /** As precise as Postgres, so that a time read from a row equals the one in memory */
    private fun Instant.storable(): Instant = truncatedTo(ChronoUnit.MICROS)

    /** Postgres rejects null characters, and a result that cannot be stored would be requested again and again */
    private fun storable(detail: String): String = detail.replace("\u0000", "").take(MAX_DETAIL_LENGTH)

    /** A price the column cannot hold would make the whole run fail, again and again. The status is still worth storing */
    private fun storable(
        price: StayPrice,
        target: String,
    ): StayPrice? {
        // Rounded like in the column, so that everyone sees the same price
        if (price.total in
            MIN_PRICE..MAX_PRICE
        ) {
            return price.copy(total = price.total.setScale(2, RoundingMode.HALF_UP))
        }
        log.warn { "Ignored an impossible price for $target: ${price.total}" }
        return null
    }

    /** Sets what the result says about the listing, but not the times */
    private fun VoteOptionAvailabilityRecord.setResult(result: AvailabilityResult?) {
        status = result?.status?.name
        detail = result?.detail
        priceTotal = result?.price?.total
        priceGuests = result?.price?.guests
        priceNights = result?.price?.nights
    }

    private companion object {
        val MIN_FIRST_DELAY: Duration = Duration.ofMinutes(5)
        val MAX_FIRST_DELAY: Duration = Duration.ofMinutes(60)
        val MIN_GAP: Duration = Duration.ofMinutes(8)
        val MAX_GAP: Duration = Duration.ofMinutes(25)

        /** From the end of a check to the start of the next instant one of the same site */
        val INSTANT_SPACING: Duration = Duration.ofSeconds(3)

        /** Only stops a bug or a loop, normal use stays far below */
        const val INSTANT_LIMIT = 30
        val INSTANT_LIMIT_PERIOD: Duration = Duration.ofHours(1)
        val MIN_INTERVAL: Duration = Duration.ofHours(18)
        val MAX_INTERVAL: Duration = Duration.ofHours(30)
        val MIN_PAUSE: Duration = Duration.ofHours(24)
        val MAX_PAUSE: Duration = Duration.ofHours(48)
        val MAX_RETRY_AFTER: Duration = Duration.ofDays(365)

        /** A day divided by the average gap */
        val DAILY_CAPACITY = Duration.ofDays(1).dividedBy(MIN_GAP.plus(MAX_GAP).dividedBy(2)).toInt()
        val CAPACITY_WARNING_INTERVAL: Duration = Duration.ofDays(1)

        /** What `price_total` can hold; Postgres rounds further decimals */
        val MIN_PRICE = BigDecimal("0.01")
        val MAX_PRICE = BigDecimal("99999999.99")

        const val MAX_DETAIL_LENGTH = 500
        val PAUSE_MARKER = Regex("""^blocked until (\S+) by (.+?): """)
    }
}
