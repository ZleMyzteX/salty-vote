package er.codes.saltyvote.availability

import com.zaxxer.hikari.HikariDataSource
import er.codes.saltyvote.jooq.tables.daos.VoteOptionAvailabilityDao
import er.codes.saltyvote.jooq.tables.pojos.VoteOptionAvailability
import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.jooq.tables.pojos.Votes
import er.codes.saltyvote.jooq.tables.references.VOTES
import er.codes.saltyvote.vote.VoteTestSupport
import org.jooq.DSLContext
import org.jooq.JSONB
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import javax.sql.DataSource
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Each test creates its own service with its own checkers. A second service on the same database is a restart.
 */
@ExtendWith(OutputCaptureExtension::class)
class AvailabilityCheckServiceTest : VoteTestSupport() {
    @Autowired lateinit var dsl: DSLContext

    @Autowired lateinit var dataSource: DataSource

    @Autowired lateinit var availabilityDao: VoteOptionAvailabilityDao

    private val start = Instant.parse("2027-01-01T12:00:00Z")
    private val checker = RecordingChecker("stub")
    private val price = StayPrice(BigDecimal("1047.20"), guests = 4, nights = 27)
    private val vote by lazy { vote(user()) }

    /** The shortest and the longest possible delays */
    private object Shortest : Random() {
        override fun nextBits(bitCount: Int) = 0

        override fun nextLong(
            from: Long,
            until: Long,
        ) = from
    }

    private object Longest : Random() {
        override fun nextBits(bitCount: Int) = 0

        override fun nextLong(
            from: Long,
            until: Long,
        ) = until - 1
    }

    private class RecordingChecker(
        site: String,
        private val stub: StubAvailabilityChecker = StubAvailabilityChecker(site),
    ) : AvailabilityChecker by stub {
        val calls = mutableListOf<String>()
        var answer: (String) -> CheckResult = { CheckResult.Checked(AvailabilityStatus.FREE) }

        override fun check(target: String): CheckResult {
            calls += target
            return answer(target)
        }
    }

    // The database is shared with the other tests in this context
    @BeforeEach
    fun deleteVotes() {
        dsl.deleteFrom(VOTES).execute()
    }

    private fun service(
        random: Random = Shortest,
        checkers: List<AvailabilityChecker> = listOf(checker),
        configure: AvailabilityProperties.() -> Unit = {},
    ) = AvailabilityCheckService(
        dsl,
        AvailabilityCheckers(checkers, AvailabilityProperties().apply(configure)),
        random,
        RecentResults(),
    )

    private fun link(
        id: Int = 1,
        site: String = "stub",
        from: String = "2027-07-03",
    ) = "https://$site.invalid/listing/$id?from=$from&to=2027-07-30"

    private fun row(option: VoteOptions): VoteOptionAvailability? = availabilityDao.fetchOneByVoteOptionId(option.id!!)

    private fun price(option: VoteOptions): StayPrice? =
        row(option)!!.let { row -> row.priceTotal?.let { StayPrice(it, row.priceGuests, row.priceNights!!) } }

    private fun next(option: VoteOptions): Instant = row(option)!!.nextCheckAt!!.toInstant()

    private fun checkedAt(option: VoteOptions): Instant? = row(option)!!.checkedAt?.toInstant()

    private fun insertRow(
        option: VoteOptions,
        target: String,
        next: Instant,
        status: AvailabilityStatus? = null,
        checked: Instant? = null,
        site: String = "stub",
    ) = availabilityDao.insert(
        VoteOptionAvailability(
            voteOptionId = option.id,
            site = site,
            target = target,
            status = status?.name,
            checkedAt = checked?.atOffset(ZoneOffset.UTC),
            nextCheckAt = next.atOffset(ZoneOffset.UTC),
        ),
    )

    /** An option whose check is overdue since [overdue] */
    private fun dueOption(
        link: String,
        overdue: Duration = 1.hours,
        vote: Votes = this.vote,
        site: String = "stub",
    ) = option(vote, link).also { insertRow(it, link, start - overdue, site = site) }

    private fun changeLink(
        option: VoteOptions,
        link: String,
    ) = voteOptionsDao.update(option.copy(data = JSONB.valueOf("{${optionFields(link)}}")))

    private fun setDone(done: Boolean) = votesDao.update(vote.copy(done = done))

    /** Runs the job every minute like the scheduler, or every 10 minutes over long periods; always at the end */
    private fun AvailabilityCheckService.run(
        from: Instant,
        duration: Duration,
    ) {
        val total = duration.toMinutes().toInt()
        val step = if (duration > 3.hours) 10 else 1
        ((0 until total step step) + total).forEach { checkNext(from + it.minutes) }
    }

    private fun block(retryAfter: Duration? = null) {
        checker.answer = { CheckResult.Blocked("HTTP 429", retryAfter) }
    }

    private fun answerPrice(price: StayPrice?) {
        checker.answer = { CheckResult.Checked(AvailabilityStatus.FREE, price = price) }
    }

    private fun unblock() {
        checker.answer = { CheckResult.Checked(AvailabilityStatus.FREE) }
    }

    @Test
    fun `a new option is first checked after 5 to 60 minutes`() {
        val early = option(vote, link(1))
        service(Shortest).checkNext(start)
        val late = option(vote, link(2))
        service(Longest).checkNext(start)

        assertEquals(start + 5.minutes, next(early))
        assertEquals(start + 60.minutes, next(late))
        assertNull(row(early)!!.status)
        assertEquals(emptyList(), checker.calls)

        service().checkNext(start + 5.minutes)
        assertEquals(listOf(link(1)), checker.calls)
    }

    @Test
    fun `the next check follows after 18 to 30 hours`() {
        val first = dueOption(link(1))
        service(Shortest).checkNext(start)
        assertEquals(start + 18.hours, next(first))
        assertEquals("FREE", row(first)!!.status)
        assertEquals(start, checkedAt(first))

        val second = dueOption(link(2))
        service(Longest).checkNext(start + 1.hours)
        assertEquals(start + 31.hours, next(second))
    }

    @Test
    fun `delays stay within their bounds and vary`() {
        val options = (1..40).map { option(vote, link(it)) }
        service(Random(1)).checkNext(start)

        val delays = options.map { Duration.between(start, next(it)) }
        assertTrue(delays.all { it in 5.minutes..60.minutes })
        assertTrue(delays.distinct().size > 20)
    }

    @Test
    fun `overdue rows are worked off one per gap, the most overdue first`() {
        dueOption(link(1), overdue = 1.hours)
        dueOption(link(2), overdue = 3.hours)
        dueOption(link(3), overdue = 2.hours)
        val service = service(Shortest)

        service.run(start, 7.minutes)
        assertEquals(listOf(link(2)), checker.calls)
        service.checkNext(start + 8.minutes)
        assertEquals(listOf(link(2), link(3)), checker.calls)
        service.run(start + 9.minutes, 6.minutes)
        assertEquals(2, checker.calls.size)
        service.checkNext(start + 16.minutes)
        assertEquals(listOf(link(2), link(3), link(1)), checker.calls)
    }

    @Test
    fun `the gap lasts up to 25 minutes`() {
        repeat(2) { dueOption(link(it)) }
        val service = service(Longest)

        service.run(start, 24.minutes)
        assertEquals(1, checker.calls.size)
        service.checkNext(start + 25.minutes)
        assertEquals(2, checker.calls.size)
    }

    @Test
    fun `the gap holds after a restart, also if the link of the checked option changed`() {
        val checked = dueOption(link(1), overdue = 2.hours)
        dueOption(link(2))
        service().run(start, 1.minutes)
        changeLink(checked, link(3))
        service().checkNext(start + 2.minutes)
        assertNull(row(checked)!!.status)

        service().run(start + 3.minutes, 4.minutes)
        assertEquals(listOf(link(1)), checker.calls)
        service().checkNext(start + 8.minutes)
        assertEquals(listOf(link(1), link(2)), checker.calls)
    }

    @Test
    fun `options with the same target share one check`() {
        val first = dueOption(link(1))
        val second = option(vote, link(1) + "&tracking=1")
        val otherVote = option(vote(user()), link(1))
        checker.answer = { CheckResult.Checked(AvailabilityStatus.BOOKED, "taken") }

        service().run(start, 17.hours)

        assertEquals(listOf(link(1)), checker.calls)
        listOf(first, second, otherVote).forEach {
            assertEquals("BOOKED", row(it)!!.status)
            assertEquals("taken", row(it)!!.detail)
            assertEquals(start, checkedAt(it))
            assertEquals(start + 18.hours, next(it))
        }
    }

    @Test
    fun `a new option takes over a recent result instead of causing a check`() {
        dueOption(link(1))
        val service = service()
        service.checkNext(start)

        val added = option(vote, link(1))
        service.checkNext(start + 1.minutes)
        assertEquals("FREE", row(added)!!.status)
        assertEquals(start, checkedAt(added))
        assertEquals(start + 18.hours, next(added))

        service.run(start + 2.minutes, 17.hours)
        assertEquals(1, checker.calls.size)
    }

    @Test
    fun `changed dates cause a new check within the usual delay`() {
        val option = dueOption(link(1))
        val service = service()
        service.checkNext(start)

        changeLink(option, link(1, from = "2027-07-10"))
        service.checkNext(start + 10.minutes)
        assertEquals(link(1, from = "2027-07-10"), row(option)!!.target)
        assertNull(row(option)!!.status)
        assertEquals(start + 15.minutes, next(option))

        service.checkNext(start + 15.minutes)
        assertEquals(listOf(link(1), link(1, from = "2027-07-10")), checker.calls)
        assertEquals("FREE", row(option)!!.status)
    }

    @Test
    fun `a change that keeps the target keeps the result`() {
        val option = dueOption(link(1))
        val service = service()
        service.checkNext(start)
        val before = row(option)

        changeLink(option, link(1) + "&tracking=1")
        service.checkNext(start + 1.minutes)

        assertEquals(before, row(option))
    }

    @Test
    fun `a result is not stored if the link changed during the check`() {
        val changed = dueOption(link(1))
        val unchanged = dueOption(link(1))
        dueOption(link(2), overdue = 1.minutes)
        checker.answer = {
            changeLink(changed, link(3))
            CheckResult.Checked(AvailabilityStatus.BOOKED)
        }

        service().checkNext(start)
        assertNull(row(changed)!!.status)
        assertEquals("BOOKED", row(unchanged)!!.status)

        unblock()
        val restarted = service()
        restarted.checkNext(start + 1.minutes)
        assertEquals(link(3), row(changed)!!.target)
        assertNull(row(changed)!!.status)
        assertEquals(start + 6.minutes, next(changed))

        // The gap counts nevertheless
        restarted.run(start + 2.minutes, 5.minutes)
        assertEquals(1, checker.calls.size)
        restarted.run(start + 8.minutes, 8.minutes)
        assertEquals(listOf(link(1), link(2), link(3)), checker.calls)
    }

    @Test
    fun `the price is stored for all options with the target, and replaced by the next check`() {
        val first = dueOption(link(1))
        val second = dueOption(link(1))
        val service = service()

        answerPrice(price)
        service.checkNext(start)
        assertEquals(listOf(price, price), listOf(first, second).map(::price))

        answerPrice(price.copy(total = BigDecimal("990.00"), guests = null))
        service.checkNext(start + 18.hours)
        assertEquals(price.copy(total = BigDecimal("990.00"), guests = null), price(first))

        answerPrice(null)
        service.checkNext(start + 36.hours)
        assertEquals("FREE", row(first)!!.status)
        assertNoPrice(first)
        assertNoPrice(second)
    }

    @Test
    fun `a new option takes over the price with the result`() {
        dueOption(link(1))
        answerPrice(price)
        val service = service()
        service.checkNext(start)

        val added = option(vote, link(1))
        service.checkNext(start + 1.minutes)

        assertEquals(price, price(added))
        assertEquals(1, checker.calls.size)
    }

    @Test
    fun `an outdated price is replaced when a newer result without one is taken over`() {
        val option = dueOption(link(1))
        answerPrice(price)
        service().checkNext(start)
        assertEquals(price, price(option))

        val newer = option(vote, link(1))
        insertRow(newer, link(1), start + 19.hours, AvailabilityStatus.FREE, checked = start + 1.hours)
        service().checkNext(start + 2.hours)

        assertEquals(start + 1.hours, checkedAt(option))
        assertNoPrice(option)
    }

    @Test
    fun `a changed target resets the price`() {
        val option = dueOption(link(1))
        answerPrice(price)
        val service = service()
        service.checkNext(start)

        changeLink(option, link(2))
        service.checkNext(start + 1.minutes)

        assertNull(row(option)!!.status)
        assertNoPrice(option)
    }

    @Test
    fun `a price is not stored if the link changed during the check`() {
        val changed = dueOption(link(1))
        val unchanged = dueOption(link(1))
        checker.answer = {
            changeLink(changed, link(3))
            CheckResult.Checked(AvailabilityStatus.FREE, price = price)
        }

        service().checkNext(start)

        assertNoPrice(changed)
        assertEquals(price, price(unchanged))
    }

    @Test
    fun `a block removes the price`() {
        val option = dueOption(link(1))
        answerPrice(price)
        val service = service()
        service.checkNext(start)

        block()
        service.checkNext(start + 18.hours)

        assertEquals("UNREACHABLE", row(option)!!.status)
        assertNoPrice(option)
    }

    @Test
    fun `a price that cannot be stored does not lose the status`() {
        val impossible = listOf("100000000", "99999999.995", "1E+1000000", "0", "0.004", "-5")
        val options = impossible.indices.map { dueOption(link(it)) }
        val service = service()
        checker.answer = { target ->
            val total = BigDecimal(impossible[target.substringAfter("listing/").substringBefore("?").toInt()])
            CheckResult.Checked(AvailabilityStatus.FREE, price = price.copy(total = total))
        }

        service.run(start, 1.hours)

        assertEquals(impossible.size, checker.calls.size)
        options.forEach {
            assertEquals("FREE", row(it)!!.status)
            assertNoPrice(it)
        }
    }

    @Test
    fun `the largest price and further decimals can be stored`() {
        val largest = dueOption(link(1))
        answerPrice(price.copy(total = BigDecimal("99999999.99")))
        service().checkNext(start)
        assertEquals(BigDecimal("99999999.99"), row(largest)!!.priceTotal)

        val decimals = dueOption(link(2))
        answerPrice(price.copy(total = BigDecimal("633.7549")))
        service().checkNext(start + 1.hours)
        assertEquals(BigDecimal("633.75"), row(decimals)!!.priceTotal)
    }

    private fun assertNoPrice(option: VoteOptions) =
        row(
            option,
        )!!.let { assertEquals(listOf(null, null, null), listOf(it.priceTotal, it.priceGuests, it.priceNights)) }

    @Test
    fun `an option deleted during the check is ignored`() {
        val option = dueOption(link(1))
        dueOption(link(2), overdue = 1.minutes)
        checker.answer = {
            voteOptionsDao.deleteById(option.id!!)
            CheckResult.Checked(AvailabilityStatus.FREE)
        }
        val service = service()

        service.run(start, 7.minutes)
        assertNull(row(option))
        assertEquals(1, checker.calls.size)
        service.checkNext(start + 8.minutes)
        assertEquals(2, checker.calls.size)
    }

    @Test
    fun `rows without a target are dropped`() {
        val past = dueOption(link(1, from = "2026-12-31"))
        val unsupported = dueOption(link(2))
        changeLink(unsupported, "https://other.invalid/listing/2")

        service().checkNext(start)

        assertNull(row(past))
        assertNull(row(unsupported))
        assertEquals(emptyList(), checker.calls)
    }

    @Test
    fun `whether dates are past is decided in UTC`() {
        val option = dueOption(link(1, from = "2027-01-01"))

        service().checkNext(Instant.parse("2027-01-01T23:59:00Z"))
        assertNotNull(row(option))
        service().checkNext(Instant.parse("2027-01-02T00:00:00Z"))
        assertNull(row(option))
    }

    @Test
    fun `done votes are not checked, and reopening one causes no burst`() {
        val options = (1..3).map { dueOption(link(it)) }
        val unchecked = option(vote, link(4))
        setDone(true)
        val service = service()

        service.run(start, 2.hours)
        assertEquals(emptyList(), checker.calls)
        assertNull(row(unchecked))
        assertEquals(start - 1.hours, next(options[0]))

        setDone(false)
        service.run(start + 3.hours, 7.minutes)
        assertEquals(1, checker.calls.size)
        service.run(start + 3.hours + 8.minutes, 7.minutes)
        assertEquals(2, checker.calls.size)
    }

    @Test
    fun `a reopened vote takes over a recent result`() {
        val option = option(vote, link(1))
        insertRow(option, link(1), start - 1.hours, AvailabilityStatus.BOOKED, start - 20.hours)
        setDone(true)
        dueOption(link(1), vote = vote(user()))
        // Its link means something else now, so the check must not touch it
        changeLink(option, link(9))
        val service = service()
        service.checkNext(start)

        changeLink(option, link(1))
        votesDao.update(vote.copy(done = false))
        service.run(start + 1.minutes, 3.hours)

        assertEquals(1, checker.calls.size)
        assertEquals("FREE", row(option)!!.status)
        assertEquals(start, checkedAt(option))
    }

    @Test
    fun `votes with past vacation dates are still checked`() {
        votesDao.update(
            vote.copy(vacationStart = LocalDate.parse("2026-07-03"), vacationEnd = LocalDate.parse("2026-07-10")),
        )
        val option = dueOption(link(1))

        service().checkNext(start)

        assertEquals("FREE", row(option)!!.status)
    }

    @Test
    fun `a disabled site is neither checked nor changed`() {
        val other = RecordingChecker("other")
        val disabled = dueOption(link(1), overdue = 5.hours)
        val enabled = dueOption(link(1, site = "other"), site = "other")
        val added = option(vote, link(2))
        val before = row(disabled)

        service(checkers = listOf(checker, other)) { disabledSites = setOf("stub") }.run(start, 2.hours)

        assertEquals(emptyList(), checker.calls)
        assertEquals(before, row(disabled))
        assertNull(row(added))
        assertEquals("FREE", row(enabled)!!.status)
    }

    @Test
    fun `nothing happens when switched off`() {
        val before = dueOption(link(1)).let(::row)

        service { enabled = false }.run(start, 1.hours)

        assertEquals(emptyList(), checker.calls)
        assertEquals(before, availabilityDao.findAll().single())
    }

    @Test
    fun `a throwing checker does not stop the job`() {
        val broken = dueOption(link(1), overdue = 2.hours)
        val fine = dueOption(link(2))
        checker.answer = {
            if (it == link(1)) error("bug\u0000") else CheckResult.Checked(AvailabilityStatus.FREE)
        }

        service().run(start, 17.hours)

        // No early retry either
        assertEquals(listOf(link(1), link(2)), checker.calls)
        assertEquals("UNREACHABLE", row(broken)!!.status)
        assertEquals(start + 18.hours, next(broken))
        assertEquals("FREE", row(fine)!!.status)
    }

    @Test
    fun `an unreachable listing is retried at the normal interval`() {
        dueOption(link(1))
        checker.answer = { CheckResult.Checked(AvailabilityStatus.UNREACHABLE, "timeout") }
        val service = service()

        service.run(start, 18.hours - 1.minutes)
        assertEquals(1, checker.calls.size)
        service.checkNext(start + 18.hours)
        assertEquals(2, checker.calls.size)
    }

    @Test
    fun `a block pauses the whole site and only this site`() {
        val other = RecordingChecker("other")
        val blocked = dueOption(link(1), overdue = 9.hours)
        val waiting = option(vote, link(2))
        insertRow(waiting, link(2), start - 1.hours, AvailabilityStatus.BOOKED, start - 20.hours)
        val late = option(vote, link(3))
        insertRow(late, link(3), start + 60.hours, AvailabilityStatus.FREE, start - 1.hours)
        val otherSite = dueOption(link(1, site = "other"), site = "other")
        block()
        val service = service(checkers = listOf(checker, other))

        service.run(start, 24.hours - 1.minutes)

        assertEquals(listOf(link(1)), checker.calls)
        assertEquals("UNREACHABLE", row(blocked)!!.status)
        assertEquals(start, checkedAt(blocked))
        assertEquals(start + 24.hours, next(blocked))
        assertEquals("BOOKED", row(waiting)!!.status)
        assertEquals(start - 20.hours, checkedAt(waiting))
        assertEquals(start + 24.hours, next(waiting))
        assertEquals(start + 60.hours, next(late))
        assertEquals("FREE", row(otherSite)!!.status)

        unblock()
        service.checkNext(start + 24.hours)
        assertEquals(2, checker.calls.size)
    }

    @Test
    fun `a pause lasts up to 48 hours, or longer if the site asks for it`() {
        val option = dueOption(link(1))
        block(retryAfter = 1.hours)
        service(Longest).checkNext(start)
        assertEquals(start + 48.hours, next(option))

        block(retryAfter = 72.hours)
        service(Longest).checkNext(start + 48.hours)
        assertEquals(start + 120.hours, next(option))

        // An absurd value must not break the job
        block(retryAfter = Duration.ofSeconds(Long.MAX_VALUE))
        service(Longest).checkNext(start + 120.hours)
        assertEquals(start + 120.hours + Duration.ofDays(365), next(option))
    }

    @Test
    fun `new options and changed links wait for the end of the pause`() {
        val blocked = dueOption(link(1))
        val other = option(vote, link(2))
        insertRow(other, link(2), start + 1.hours)
        block()
        val service = service()
        service.checkNext(start)

        val added = option(vote, link(3))
        changeLink(other, link(4))
        changeLink(blocked, link(5))
        service.checkNext(start + 1.minutes)

        listOf(blocked, other, added).forEach { assertEquals(start + 24.hours, next(it)) }
    }

    @Test
    fun `the pause survives a restart, whatever happens to the blocked option`() {
        val other = option(vote, link(2))
        insertRow(other, link(2), start + 1.hours, AvailabilityStatus.BOOKED, start - 20.hours)
        val scenarios =
            mapOf<String, (VoteOptions) -> Unit>(
                "nothing" to {},
                "new dates" to { changeLink(it, link(1, from = "2027-07-10")) },
                "target of another option" to { changeLink(it, link(2)) },
                "unsupported link" to { changeLink(it, "https://other.invalid/listing/1") },
                "deleted" to { voteOptionsDao.deleteById(it.id!!) },
            )

        var time = start
        scenarios.forEach { (name, change) ->
            val calls = checker.calls.size
            val blocked = option(vote, link(1)).also { insertRow(it, link(1), time - 1.hours) }
            block()
            service().run {
                checkNext(time)
                change(blocked)
                checkNext(time + 1.minutes)
            }
            assertEquals(calls + 1, checker.calls.size, name)

            val restarted = service()
            restarted.checkNext(time + 2.minutes)
            val added = option(vote, link(7))
            restarted.run(time + 3.minutes, 23.hours)

            assertEquals(calls + 1, checker.calls.size, name)
            assertEquals(time + 24.hours, next(added), name)
            assertEquals("BOOKED", row(other)!!.status, name)

            voteOptionsDao.deleteById(added.id!!)
            voteOptionsDao.deleteById(blocked.id!!)
            time += 24.hours
        }
    }

    @Test
    fun `no transaction or connection is held during the check`() {
        dueOption(link(1))
        val pool = dataSource.unwrap(HikariDataSource::class.java).hikariPoolMXBean
        var active = -1
        checker.answer = {
            active = pool.activeConnections
            CheckResult.Checked(AvailabilityStatus.FREE)
        }

        service().checkNext(start)

        assertEquals(0, active)
    }

    @Test
    fun `too many listings are reported once a day`(output: CapturedOutput) {
        val message = "listings to check, but only about 87 fit into a day"
        repeat(87) { option(vote, link(it)) }
        option(vote, link(1))
        val service = service()
        service.checkNext(start)
        assertFalse(message in output.all)

        option(vote, link(87))
        service.run(start + 1.minutes, 3.minutes)
        assertEquals(1, output.all.split("88 $message").size - 1)

        service.checkNext(start + 25.hours)
        assertEquals(2, output.all.split("88 $message").size - 1)
    }

    private companion object {
        val Int.minutes: Duration get() = Duration.ofMinutes(toLong())
        val Int.hours: Duration get() = Duration.ofHours(toLong())
    }
}
