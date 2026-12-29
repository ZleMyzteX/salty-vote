package er.codes.saltyvote.availability

import com.zaxxer.hikari.HikariDataSource
import er.codes.saltyvote.jooq.tables.daos.VoteOptionAvailabilityDao
import er.codes.saltyvote.jooq.tables.pojos.VoteOptionAvailability
import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.jooq.tables.references.VOTES
import er.codes.saltyvote.vote.VoteTestSupport
import org.jooq.DSLContext
import org.jooq.JSONB
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import javax.sql.DataSource
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The instant check together with the job. Time only passes when a test or the replaced waiting lets it, and threads
 * are synchronized with latches; the timeouts only end a test that would otherwise hang.
 */
@ExtendWith(OutputCaptureExtension::class)
class ListingCheckServiceTest : VoteTestSupport() {
    @Autowired lateinit var dsl: DSLContext

    @Autowired lateinit var dataSource: DataSource

    @Autowired lateinit var availabilityDao: VoteOptionAvailabilityDao

    private val start = Instant.parse("2027-01-01T12:00:00Z")
    private val clock = TestClock(start)
    private val checker = TestChecker("stub")
    private val other = TestChecker("other")
    private val price = StayPrice(BigDecimal("1047.20"), guests = 4, nights = 27)
    private val vote by lazy { vote(user()) }
    private val threads = Executors.newCachedThreadPool()

    private val waits = CopyOnWriteArrayList<Duration>()

    /** What happens when a caller has to wait; by default the time passes at once */
    @Volatile
    private var onWait: (CountDownLatch, Duration) -> Unit = { _, atMost -> clock.advance(atMost) }

    private class TestClock(
        start: Instant,
    ) : Clock() {
        private val now = AtomicReference(start)

        fun advance(duration: Duration) {
            now.updateAndGet { it + duration }
        }

        override fun instant(): Instant = now.get()

        override fun getZone(): ZoneId = ZoneOffset.UTC

        override fun withZone(zone: ZoneId) = this
    }

    private class TestChecker(
        site: String,
        private val stub: StubAvailabilityChecker = StubAvailabilityChecker(site),
    ) : AvailabilityChecker by stub {
        val calls = CopyOnWriteArrayList<String>()

        @Volatile
        var answer: (String) -> CheckResult = { CheckResult.Checked(AvailabilityStatus.FREE) }

        override fun hasDates(target: String) = stub.hasDates(target)

        override fun check(target: String): CheckResult {
            calls += target
            return answer(target)
        }
    }

    /** The shortest possible delays */
    private object Shortest : Random() {
        override fun nextBits(bitCount: Int) = 0

        override fun nextLong(
            from: Long,
            until: Long,
        ) = from
    }

    /** All beans of one application; a second one on the same database is a restart */
    private inner class App(
        configure: AvailabilityProperties.() -> Unit = {},
    ) {
        private val checkers =
            AvailabilityCheckers(listOf(checker, other), AvailabilityProperties().apply(configure))
        private val recentResults = RecentResults()
        val job = AvailabilityCheckService(dsl, checkers, Shortest, recentResults, clock)
        val instant =
            ListingCheckService(checkers, job, clock) { released, atMost ->
                waits += atMost
                onWait(released, atMost)
            }
        val read = AvailabilityReadService(dsl, checkers, recentResults, clock)

        fun check(link: String) = instant.check(link)

        fun dot(option: VoteOptions) =
            read.forOptions(vote, listOf(option), start.atOffset(ZoneOffset.UTC).toLocalDate())[option.id]
    }

    /** Stops the checker in the middle of a request until [release] is called */
    private inner class PausedRequest(
        private val result: CheckResult = CheckResult.Checked(AvailabilityStatus.FREE),
    ) {
        private val sent = CountDownLatch(1)
        private val released = CountDownLatch(1)

        init {
            checker.answer = {
                sent.countDown()
                released.awaitOrFail()
                result
            }
        }

        fun awaitSent() = sent.awaitOrFail()

        fun release() {
            checker.answer = { CheckResult.Checked(AvailabilityStatus.FREE) }
            released.countDown()
        }
    }

    // The database is shared with the other tests in this context
    @BeforeEach
    fun deleteVotes() {
        dsl.deleteFrom(VOTES).execute()
    }

    @AfterEach
    fun stopThreads() {
        threads.shutdownNow()
    }

    private fun <T> async(block: () -> T): Future<T> = threads.submit<T> { block() }

    private fun <T> Future<T>.result(): T = get(20, TimeUnit.SECONDS)

    /** Callers wait for running checks for real, spacing still passes at once. @return released once per waiting caller */
    private fun waitForRunningChecks(callers: Int): CountDownLatch {
        val waiting = CountDownLatch(callers)
        onWait = { released, atMost ->
            if (atMost <= 3.seconds) {
                clock.advance(atMost)
            } else {
                waiting.countDown()
                released.awaitOrFail()
            }
        }
        return waiting
    }

    private fun link(
        id: Int = 1,
        site: String = "stub",
        from: String = "2027-07-03",
    ) = "https://$site.invalid/listing/$id?from=$from&to=2027-07-30"

    private fun row(option: VoteOptions): VoteOptionAvailability? = availabilityDao.fetchOneByVoteOptionId(option.id!!)

    private fun next(option: VoteOptions): Instant = row(option)!!.nextCheckAt!!.toInstant()

    private fun optionWithRow(
        link: String,
        next: Instant = start - 1.hours,
        status: AvailabilityStatus? = null,
        checked: Instant? = null,
        price: StayPrice? = null,
    ) = option(vote, link).also {
        availabilityDao.insert(
            VoteOptionAvailability(
                voteOptionId = it.id,
                site = "stub",
                target = link,
                status = status?.name,
                checkedAt = checked?.atOffset(ZoneOffset.UTC),
                nextCheckAt = next.atOffset(ZoneOffset.UTC),
                priceTotal = price?.total,
                priceGuests = price?.guests,
                priceNights = price?.nights,
            ),
        )
    }

    private fun answer(
        status: AvailabilityStatus,
        price: StayPrice? = null,
    ) {
        checker.answer = { CheckResult.Checked(status, price = price) }
    }

    private fun block() {
        checker.answer = { CheckResult.Blocked("HTTP 429", retryAfter = null) }
    }

    private fun assertNotNow(result: ListingCheckDto) =
        assertEquals(ListingCheckDto(ListingCheckOutcome.NOT_NOW), result)

    private fun assertChecked(
        status: AvailabilityStatus,
        result: ListingCheckDto,
    ) {
        assertEquals(ListingCheckOutcome.CHECKED, result.outcome)
        assertEquals(status, result.availability?.status)
    }

    private fun withoutTable(block: () -> Unit) {
        dsl.execute("alter table vote_option_availability rename to hidden")
        try {
            block()
        } finally {
            dsl.execute("alter table hidden rename to vote_option_availability")
        }
    }

    @Test
    fun `there is nothing to check without a supported site, dates in the future or the feature`() {
        val nothing = ListingCheckDto(ListingCheckOutcome.NOTHING_TO_CHECK)
        val app = App()

        assertEquals(nothing, app.check("https://unsupported.invalid/listing/1?from=2027-07-03"))
        assertEquals(nothing, app.check("not a link"))
        assertEquals(nothing, app.check("https://stub.invalid/listing/1"))
        assertEquals(nothing, app.check(link(from = "2026-12-31")))
        assertEquals(nothing, App { enabled = false }.check(link()))
        assertEquals(nothing, App { disabledSites = setOf("stub") }.check(link()))
        assertEquals(emptyList(), checker.calls)
    }

    @Test
    fun `the answer contains the status, the time and the price`() {
        answer(AvailabilityStatus.FREE, price.copy(total = BigDecimal("1047.2")))

        val result = App().check(link())

        val expected =
            OptionAvailabilityDto(
                AvailabilityStatus.FREE,
                start.atOffset(ZoneOffset.UTC),
                StayPriceDto(BigDecimal("1047.20"), 4, 27),
            )
        assertEquals(ListingCheckDto(ListingCheckOutcome.CHECKED, expected), result)
        assertEquals(emptyList(), waits)
    }

    @Test
    fun `a result is reused for an hour`() {
        val app = App()
        val first = app.check(link())

        clock.advance(1.hours)
        assertEquals(first, app.check(link() + "&tracking=1"))
        assertEquals(1, checker.calls.size)

        clock.advance(1.seconds)
        assertChecked(AvailabilityStatus.FREE, app.check(link()))
        assertEquals(2, checker.calls.size)
    }

    @Test
    fun `a recent result of any option is reused with its price`() {
        optionWithRow(link(1), start + 1.hours, AvailabilityStatus.BOOKED, start - 1.hours, price)
        optionWithRow(link(1), start + 1.hours, AvailabilityStatus.FREE, start - 59.minutes, price)
        optionWithRow(link(2), start + 1.hours, AvailabilityStatus.FREE, start - 61.minutes)
        val app = App()

        val reused = app.check(link(1))
        assertChecked(AvailabilityStatus.FREE, reused)
        assertEquals(StayPriceDto(BigDecimal("1047.20"), 4, 27), reused.availability?.price)
        assertEquals(start - 59.minutes, reused.availability?.checkedAt?.toInstant())
        assertEquals(emptyList(), checker.calls)
        // The option saved now shows it before the job has seen it
        assertEquals(reused.availability, app.dot(option(vote, link(1))))

        app.check(link(2))
        assertEquals(listOf(link(2)), checker.calls)
    }

    @Test
    fun `a result of the job is reused`() {
        optionWithRow(link())
        val app = App()
        app.job.checkNext()

        assertChecked(AvailabilityStatus.FREE, app.check(link()))
        assertEquals(1, checker.calls.size)
    }

    @Test
    fun `simultaneous calls for the same target share one check`() {
        val app = App()
        val request = PausedRequest(CheckResult.Checked(AvailabilityStatus.BOOKED))
        val waiting = waitForRunningChecks(callers = 3)

        val first = async { app.check(link()) }
        request.awaitSent()
        val others = (1..3).map { async { app.check(link()) } }
        waiting.awaitOrFail()
        request.release()

        assertChecked(AvailabilityStatus.BOOKED, first.result())
        others.forEach { assertEquals(first.result(), it.result()) }
        assertEquals(1, checker.calls.size)
    }

    @Test
    fun `a call for the target the job is checking shares its result`() {
        optionWithRow(link())
        val app = App()
        val request = PausedRequest(CheckResult.Checked(AvailabilityStatus.BOOKED))
        val waiting = waitForRunningChecks(callers = 1)

        val job = async { app.job.checkNext() }
        request.awaitSent()
        val caller = async { app.check(link()) }
        waiting.awaitOrFail()
        request.release()

        job.result()
        assertChecked(AvailabilityStatus.BOOKED, caller.result())
        assertEquals(1, checker.calls.size)
    }

    @Test
    fun `checks of a site are at least 3 seconds apart, counted from the end of the previous one`() {
        optionWithRow(link(1))
        val app = App()
        checker.answer = {
            clock.advance(2.seconds)
            CheckResult.Checked(AvailabilityStatus.FREE)
        }

        app.job.checkNext()
        app.check(link(2))
        clock.advance(1.seconds)
        app.check(link(3))
        app.check(link(1, site = "other"))
        clock.advance(3.seconds)
        app.check(link(4))

        assertEquals(listOf(3.seconds, 2.seconds), waits)
        assertEquals(listOf(1, 2, 3, 4).map { link(it) }, checker.calls)
    }

    @Test
    fun `a caller waits 10 seconds in total, then gives up`() {
        val app = App()
        val request = PausedRequest()
        val first = async { app.check(link(1)) }
        request.awaitSent()
        // Wakes up early now and then
        onWait = { _, atMost -> clock.advance(minOf(atMost, 4.seconds)) }

        assertNotNow(app.check(link(2)))
        assertEquals(start + 10.seconds, clock.instant())
        assertNotNow(app.check(link(1)))
        assertEquals(start + 20.seconds, clock.instant())

        request.release()
        assertChecked(AvailabilityStatus.FREE, first.result())
        assertEquals(listOf(link(1)), checker.calls)
    }

    @Test
    fun `a site never gets two requests at the same time`() {
        (1..3).forEach { optionWithRow(link(it)) }
        val app = App()
        val active = AtomicInteger()
        val tooMany = AtomicInteger()
        checker.answer = {
            if (active.incrementAndGet() > 1) tooMany.incrementAndGet()
            Thread.yield()
            active.decrementAndGet()
            CheckResult.Checked(AvailabilityStatus.FREE)
        }
        waitForRunningChecks(callers = 0)
        val go = CountDownLatch(1)

        val callers =
            (1..12).map {
                async {
                    go.awaitOrFail()
                    app.check(link(it % 6))
                }
            }
        val job =
            async {
                go.awaitOrFail()
                repeat(20) {
                    clock.advance(1.seconds)
                    app.job.checkNext()
                }
            }
        go.countDown()

        callers.forEach { it.result() }
        job.result()
        assertEquals(0, tooMany.get())
        assertEquals(checker.calls.distinct(), checker.calls)
    }

    @Test
    fun `a site gets at most 30 instant checks per hour`() {
        val app = App()
        repeat(30) {
            assertChecked(AvailabilityStatus.FREE, app.check(link(it)))
            clock.advance(1.minutes)
        }

        assertNotNow(app.check(link(30)))
        assertEquals(30, checker.calls.size)
        // Needs no request, or concerns another site
        assertChecked(AvailabilityStatus.FREE, app.check(link(29)))
        assertChecked(AvailabilityStatus.FREE, app.check(link(30, site = "other")))

        // The hour is a rolling one: only the first check has left it
        clock.advance(30.minutes)
        assertChecked(AvailabilityStatus.FREE, app.check(link(30)))
        clock.advance(10.seconds)
        assertNotNow(app.check(link(31)))
    }

    @Test
    fun `a block found by the job pauses the instant check, also after a restart`() {
        optionWithRow(link(1))
        block()
        val app = App()
        app.job.checkNext()
        answer(AvailabilityStatus.FREE)

        assertNotNow(app.check(link(2)))
        // Before the first run of the job
        val restarted = App()
        assertNotNow(restarted.check(link(2)))
        assertChecked(AvailabilityStatus.FREE, restarted.check(link(2, site = "other")))
        clock.advance(24.hours - 1.seconds)
        assertNotNow(restarted.check(link(2)))
        assertEquals(listOf(link(1)), checker.calls)
        assertEquals(emptyList(), waits)

        clock.advance(1.seconds)
        assertChecked(AvailabilityStatus.FREE, restarted.check(link(2)))
    }

    @Test
    fun `a block found by an instant check pauses the job, also after a restart`() {
        val due = optionWithRow(link(2), status = AvailabilityStatus.BOOKED, checked = start - 20.hours)
        block()
        val app = App()
        assertChecked(AvailabilityStatus.UNREACHABLE, app.check(link(1)))
        answer(AvailabilityStatus.FREE)

        assertEquals(start + 24.hours, next(due))
        assertEquals("BOOKED", row(due)!!.status)
        assertTrue(row(due)!!.detail!!.startsWith("blocked until 2027-01-02T12:00:00Z by stub: "))

        val restarted = App()
        listOf(app, restarted).forEach {
            it.job.checkNext(start + 24.hours - 1.minutes)
            assertNotNow(it.check(link(3)))
        }
        assertEquals(listOf(link(1)), checker.calls)

        restarted.job.checkNext(start + 24.hours)
        assertEquals(listOf(link(1), link(2)), checker.calls)
    }

    @Test
    fun `others can ask for the pause, also right after a restart`() {
        optionWithRow(link(1))
        val app = App()
        assertNull(app.job.pausedUntil("stub"))
        block()
        app.check(link(1))

        listOf(app, App(), App { enabled = false }).forEach {
            assertEquals(start + 24.hours, it.job.pausedUntil("stub"))
            assertNull(it.job.pausedUntil("other"))
        }
        clock.advance(24.hours)
        assertNull(app.job.pausedUntil("stub"))
    }

    @Test
    fun `a block reported by others pauses job and instant check, also after a restart`() {
        val due = optionWithRow(link(1), status = AvailabilityStatus.FREE, checked = start - 20.hours)
        val app = App()

        val end = app.job.reportBlock("stub", CheckResult.Blocked("status 429", retryAfter = 30.hours))
        assertEquals(start + 30.hours, end)
        // A shorter pause does not replace a longer one
        assertEquals(end, app.job.reportBlock("stub", CheckResult.Blocked("status 429", retryAfter = null)))

        assertEquals(end, next(due))
        assertEquals("FREE", row(due)!!.status)
        listOf(app, App()).forEach {
            it.job.checkNext(end - 1.minutes)
            assertNotNow(it.check(link(2)))
        }
        assertTrue(checker.calls.isEmpty())
    }

    @Test
    fun `a block without a row is stored as soon as there is one`() {
        block()
        val app = App()
        app.check(link(1))
        answer(AvailabilityStatus.FREE)
        app.job.checkNext()

        val saved = option(vote, link(1))
        clock.advance(1.minutes)
        app.job.checkNext()
        assertEquals(start + 24.hours, next(saved))
        assertNull(row(saved)!!.status)

        val restarted = App()
        assertNotNow(restarted.check(link(2)))
        restarted.job.checkNext(start + 23.hours)
        assertEquals(1, checker.calls.size)
    }

    @Test
    fun `a caller that waited during a block sends no request`() {
        val app = App()
        val request = PausedRequest(CheckResult.Blocked("HTTP 429", retryAfter = null))
        val waiting = waitForRunningChecks(callers = 1)

        val blocked = async { app.check(link(1)) }
        request.awaitSent()
        val queued = async { app.check(link(2)) }
        waiting.awaitOrFail()
        request.release()

        assertChecked(AvailabilityStatus.UNREACHABLE, blocked.result())
        assertNotNow(queued.result())
        assertEquals(listOf(link(1)), checker.calls)
    }

    @Test
    fun `the job skips a site during an instant check, and does not wait for it`() {
        optionWithRow(link(2))
        val app = App()
        val request = PausedRequest(CheckResult.Blocked("HTTP 429", retryAfter = null))
        val caller = async { app.check(link(1)) }
        request.awaitSent()

        // Long after the gap, so that only the running check keeps the job from starting its own
        app.job.checkNext(start + 1.hours)
        assertEquals(listOf(link(1)), checker.calls)

        request.release()
        caller.result()
        app.job.checkNext(start + 2.hours)
        assertEquals(listOf(link(1)), checker.calls)
    }

    @Test
    fun `an instant check restarts the gap of the job`() {
        optionWithRow(link(1), next = start - 2.hours)
        optionWithRow(link(2))
        val app = App()
        app.job.checkNext()
        clock.advance(5.minutes)
        app.check(link(3))

        app.job.checkNext(start + 12.minutes)
        assertEquals(listOf(link(1), link(3)), checker.calls)
        app.job.checkNext(start + 13.minutes)
        assertEquals(listOf(link(1), link(3), link(2)), checker.calls)
    }

    @Test
    fun `an option saved after the check takes over the result`() {
        val changed =
            optionWithRow(link(2), start + 5.hours, AvailabilityStatus.BOOKED, start - 13.hours)
                .copy(data = JSONB.valueOf("{${optionFields(link(1))}}"))
        answer(AvailabilityStatus.FREE, price)
        val app = App()
        val result = app.check(link(1))
        clock.advance(59.minutes)
        val saved = option(vote, link(1))
        voteOptionsDao.update(changed)

        listOf(saved, changed).forEach { assertEquals(result.availability, app.dot(it)) }
        app.job.checkNext()

        listOf(saved, changed).forEach {
            assertEquals("FREE", row(it)!!.status)
            assertEquals(start, row(it)!!.checkedAt!!.toInstant())
            assertEquals(start + 18.hours, next(it))
            assertEquals(result.availability, app.dot(it))
        }
        (1..17).forEach { app.job.checkNext(start + it.hours) }
        assertEquals(1, checker.calls.size)
        app.job.checkNext(start + 18.hours)
        assertEquals(2, checker.calls.size)
    }

    @Test
    fun `an option saved during a pause takes over the result, but not its next check`() {
        val app = App()
        app.check(link(1))
        clock.advance(30.minutes)
        block()
        app.check(link(2))

        val saved = option(vote, link(1))
        app.job.checkNext()

        assertEquals("FREE", row(saved)!!.status)
        assertEquals(start + 30.minutes + 24.hours, next(saved))
    }

    @Test
    fun `an unreachable listing is not requested again by callers, but by the job`() {
        answer(AvailabilityStatus.UNREACHABLE)
        val app = App()
        assertChecked(AvailabilityStatus.UNREACHABLE, app.check(link()))
        answer(AvailabilityStatus.FREE)
        assertChecked(AvailabilityStatus.UNREACHABLE, app.check(link()))
        assertEquals(1, checker.calls.size)

        val saved = option(vote, link())
        app.job.checkNext()
        assertNull(app.dot(saved))
        assertNull(row(saved)!!.status)
        assertEquals(start + 5.minutes, next(saved))

        app.job.checkNext(start + 8.minutes)
        assertEquals("FREE", row(saved)!!.status)
    }

    @Test
    fun `options that already have the target get the result`() {
        val waiting = optionWithRow(link(1), next = start + 5.minutes)
        val outdated = optionWithRow(link(1), status = AvailabilityStatus.BOOKED, checked = start - 20.hours)
        val different = optionWithRow(link(2), next = start + 5.hours)
        answer(AvailabilityStatus.FREE, price)

        App().check(link(1))

        listOf(waiting, outdated).forEach {
            assertEquals("FREE", row(it)!!.status)
            assertEquals(price.total, row(it)!!.priceTotal)
            assertEquals(start, row(it)!!.checkedAt!!.toInstant())
            assertEquals(start + 18.hours, next(it))
        }
        assertNull(row(different)!!.status)
        assertEquals(start + 5.hours, next(different))
    }

    @Test
    fun `neither the lock nor a connection is held during the request or while waiting`() {
        val pool = dataSource.unwrap(HikariDataSource::class.java).hikariPoolMXBean
        val connections = CopyOnWriteArrayList<Int>()
        val app = App()
        val id = AtomicInteger()

        fun probe() {
            connections += pool.activeConnections
            // Needs the lock and a connection, from another thread
            assertChecked(
                AvailabilityStatus.FREE,
                async { app.check(link(id.incrementAndGet(), site = "other")) }.result(),
            )
            clock.advance(3.seconds)
        }
        checker.answer = {
            probe()
            CheckResult.Checked(AvailabilityStatus.FREE)
        }
        onWait = { _, _ -> probe() }

        app.check(link(1))
        assertChecked(AvailabilityStatus.FREE, app.check(link(2)))

        assertEquals(listOf(0, 0, 0), connections)
    }

    @Test
    fun `a checker that throws means unreachable and does not keep the site busy`() {
        checker.answer = { error("bug") }
        val app = App()
        assertChecked(AvailabilityStatus.UNREACHABLE, app.check(link(1)))

        checker.answer = { throw StackOverflowError() }
        assertChecked(AvailabilityStatus.UNREACHABLE, app.check(link(2)))

        answer(AvailabilityStatus.FREE)
        assertChecked(AvailabilityStatus.FREE, app.check(link(3)))
    }

    @Test
    fun `an interrupted caller gets an answer and does not disturb the others`() {
        val app = App()
        val request = PausedRequest()
        val first = async { app.check(link(1)) }
        request.awaitSent()
        onWait = { _, _ -> throw InterruptedException() }

        val (result, interrupted) = async { app.check(link(1)) to Thread.interrupted() }.result()
        assertNotNow(result)
        assertTrue(interrupted)

        request.release()
        assertChecked(AvailabilityStatus.FREE, first.result())
        waitForRunningChecks(callers = 0)
        assertChecked(AvailabilityStatus.FREE, app.check(link(2)))
    }

    @Test
    fun `an interrupted request does not keep the site busy`() {
        val app = App()
        checker.answer = { throw InterruptedException() }

        val (result, interrupted) = async { app.check(link(1)) to Thread.interrupted() }.result()
        assertChecked(AvailabilityStatus.UNREACHABLE, result)
        assertTrue(interrupted)

        answer(AvailabilityStatus.FREE)
        assertChecked(AvailabilityStatus.FREE, app.check(link(2)))
    }

    @Test
    fun `a result that cannot be stored is not lost`(output: CapturedOutput) {
        val option = optionWithRow(link())
        val app = App()
        withoutTableDuringRequest(CheckResult.Checked(AvailabilityStatus.BOOKED)) {
            assertChecked(AvailabilityStatus.BOOKED, app.check(link()))
        }
        assertTrue("Could not store the result for ${link()}" in output.all)
        assertNull(row(option)!!.status)

        clock.advance(30.minutes)
        app.job.checkNext()
        assertEquals("BOOKED", row(option)!!.status)
        assertEquals(start + 18.hours, next(option))
        assertEquals(1, checker.calls.size)
    }

    @Test
    fun `a block that cannot be stored still pauses the site and is stored later`() {
        val option = optionWithRow(link(2))
        val app = App()
        withoutTableDuringRequest(CheckResult.Blocked("HTTP 429", retryAfter = null)) {
            assertChecked(AvailabilityStatus.UNREACHABLE, app.check(link(1)))
        }

        assertNotNow(app.check(link(3)))
        app.job.checkNext(start + 1.hours)
        assertNotNull(row(option)!!.detail)
        assertNotNow(App().check(link(3)))
        assertEquals(listOf(link(1)), checker.calls)
    }

    @Test
    fun `without the database there is no request, because the site may be paused`() {
        val app = App()
        withoutTable { assertNotNow(app.check(link())) }
        assertEquals(emptyList(), checker.calls)

        assertChecked(AvailabilityStatus.FREE, app.check(link()))
    }

    /** The table disappears while the website is answering */
    private fun withoutTableDuringRequest(
        result: CheckResult,
        block: () -> Unit,
    ) {
        checker.answer = {
            dsl.execute("alter table vote_option_availability rename to hidden")
            result
        }
        try {
            block()
        } finally {
            answer(AvailabilityStatus.FREE)
            dsl.execute("alter table if exists hidden rename to vote_option_availability")
        }
    }

    private companion object {
        val Int.seconds: Duration get() = Duration.ofSeconds(toLong())
        val Int.minutes: Duration get() = Duration.ofMinutes(toLong())
        val Int.hours: Duration get() = Duration.ofHours(toLong())

        fun CountDownLatch.awaitOrFail() = check(await(20, TimeUnit.SECONDS)) { "Nothing happened for 20 seconds" }
    }
}
