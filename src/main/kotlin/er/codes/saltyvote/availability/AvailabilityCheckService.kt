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
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.random.Random

/**
 * Checks the listings of all open votes about once a day, one at a time and at irregular intervals, so that the
 * websites see little and unobtrusive traffic. The vote's vacation dates play no role.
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
 * - The gap can be shorter if the row checked last was deleted or took over the result of another option.
 *
 * Not thread-safe: only the scheduler calls it, and its runs never overlap.
 */
@Service
class AvailabilityCheckService(
    private val dsl: DSLContext,
    private val checkers: AvailabilityCheckers,
    private val random: Random,
) {
    private val log = KotlinLogging.logger { }

    private var restored = false

    /** No check before this time; null if there never was one */
    private var gapEndsAt: Instant? = null
    private val pauses = mutableMapOf<String, Pause>()
    private var capacityWarnedAt: Instant? = null

    private data class Pause(
        val until: Instant,
        /** Stored in `detail` */
        val marker: String,
    )

    private val VoteOptionAvailabilityRecord.key get() = site!! to target!!

    /**
     * Brings the rows in line with the options, then checks the most overdue target if the time has come.
     */
    fun checkNext(now: Instant = Instant.now()) {
        if (checkers.enabled.isEmpty()) return

        val due = dsl.transactionResult { config -> synchronizeRows(config.dsl(), now) } ?: return

        // Set before the request, so that the gap holds whatever happens to the result
        gapEndsAt = now + randomBetween(MIN_GAP, MAX_GAP)

        // Outside of any transaction: a slow website must not block a database connection
        val result =
            runCatching { due.checker.check(due.target) }.getOrElse {
                log.error(it) { "The ${due.checker.site} checker failed for ${due.target}" }
                CheckResult.Checked(AvailabilityStatus.UNREACHABLE, "checker failed: $it")
            }
        dsl.transaction { config -> store(config.dsl(), due, result, now) }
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
            .filter { it.nextCheckAt!!.toInstant() <= now && it.site !in pauses }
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
                    row.status = null
                    row.detail = null
                    row.setPrice(null)
                    // checkedAt stays, see the class comment
                    val firstCheck = now + randomBetween(MIN_FIRST_DELAY, MAX_FIRST_DELAY)
                    row.nextCheckAt = maxOf(firstCheck, pauses[row.site]?.until ?: firstCheck).toUtc()
                }
                row
            }
    }

    /**
     * Gives options without a current result the one of another option with the same target, so that a target is not
     * requested again just because it was added, or its vote reopened, at another time of the day.
     */
    private fun reuseResults(
        active: List<VoteOptionAvailabilityRecord>,
        rows: Collection<VoteOptionAvailabilityRecord>,
        now: Instant,
    ) {
        val latest =
            rows
                .filter { it.status != null && it.checkedAt != null && it.nextCheckAt!!.toInstant() > now }
                .groupBy { it.key }
                .mapValues { (_, sameTarget) -> sameTarget.maxBy { it.checkedAt!!.toInstant() } }

        active.forEach { row ->
            val source = latest[row.key] ?: return@forEach
            val isCurrent = row.status != null && row.checkedAt?.isBefore(source.checkedAt) == false
            if (isCurrent) return@forEach
            row.status = source.status
            row.detail = source.detail
            row.priceTotal = source.priceTotal
            row.priceGuests = source.priceGuests
            row.priceNights = source.priceNights
            row.checkedAt = source.checkedAt
            row.nextCheckAt = source.nextCheckAt
        }
    }

    private fun keepPausesStored(rows: Collection<VoteOptionAvailabilityRecord>) =
        pauses.forEach { (site, pause) ->
            if (rows.none { it.detail == pause.marker }) rows.find { it.site == site }?.detail = pause.marker
        }

    private fun store(
        tx: DSLContext,
        checked: AvailabilityTarget,
        result: CheckResult,
        now: Instant,
    ) {
        val site = checked.checker.site
        val rows = tx.selectFrom(VOTE_OPTION_AVAILABILITY).where(VOTE_OPTION_AVAILABILITY.SITE.eq(site)).fetch()
        val sameTarget = rows.filter { it.target == checked.target }
        // Read again: links may have changed while the website was answering
        val options =
            tx
                .selectFrom(VOTE_OPTIONS)
                .where(VOTE_OPTIONS.ID.`in`(sameTarget.map { it.voteOptionId }))
                .fetchInto(VoteOptions::class.java)
                .associateBy { it.id }
        val stillMeant = { row: VoteOptionAvailabilityRecord ->
            options[row.voteOptionId]?.let { targetOf(it, now) } == checked
        }

        val status: AvailabilityStatus
        val detail: String?
        val price: StayPrice?
        when (result) {
            is CheckResult.Checked -> {
                log.info { "Checked ${checked.target}: ${result.status} (${result.detail}), ${result.price}" }
                status = result.status
                detail = result.detail?.let(::storable)
                price = result.price?.let { storable(it, checked.target) }
                val next = (now + randomBetween(MIN_INTERVAL, MAX_INTERVAL)).toUtc()
                // The others stay due, in case their link changes back before the next run
                sameTarget.filter(stillMeant).forEach { it.nextCheckAt = next }
            }

            is CheckResult.Blocked -> {
                val pause = pauseAfter(result, site, now)
                log.warn { "Blocked by $site, no checks there until ${pause.until}: ${result.detail}" }
                pauses[site] = pause
                status = AvailabilityStatus.UNREACHABLE
                detail = pause.marker
                price = null
                rows
                    .filter { it.nextCheckAt!!.toInstant() < pause.until }
                    .forEach { it.nextCheckAt = pause.until.toUtc() }
            }
        }

        sameTarget.forEach { row ->
            val storeResult = stillMeant(row)
            // Without the result, the time is still needed to keep the gap after a restart
            row.status = status.name.takeIf { storeResult }
            row.detail = detail.takeIf { storeResult }
            row.setPrice(price.takeIf { storeResult })
            row.checkedAt = now.toUtc()
        }
        keepPausesStored(rows)
        rows.forEach { it.store() }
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

    /** Postgres rejects null characters, and a result that cannot be stored would be requested again and again */
    private fun storable(detail: String): String = detail.replace("\u0000", "").take(MAX_DETAIL_LENGTH)

    /** A price the column cannot hold would make the whole run fail, again and again. The status is still worth storing */
    private fun storable(
        price: StayPrice,
        target: String,
    ): StayPrice? {
        if (price.total in MIN_PRICE..MAX_PRICE) return price
        log.warn { "Ignored an impossible price for $target: ${price.total}" }
        return null
    }

    private fun VoteOptionAvailabilityRecord.setPrice(price: StayPrice?) {
        priceTotal = price?.total
        priceGuests = price?.guests
        priceNights = price?.nights
    }

    private companion object {
        val MIN_FIRST_DELAY: Duration = Duration.ofMinutes(5)
        val MAX_FIRST_DELAY: Duration = Duration.ofMinutes(60)
        val MIN_GAP: Duration = Duration.ofMinutes(8)
        val MAX_GAP: Duration = Duration.ofMinutes(25)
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
