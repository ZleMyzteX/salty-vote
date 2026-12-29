package er.codes.saltyvote.availability

import er.codes.saltyvote.jooq.tables.daos.VoteOptionAvailabilityDao
import er.codes.saltyvote.jooq.tables.pojos.VoteOptionAvailability
import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.jooq.tables.pojos.Votes
import er.codes.saltyvote.vote.VoteTestSupport
import org.jooq.DSLContext
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.get
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals

class AvailabilityReadServiceTest : VoteTestSupport() {
    @Autowired lateinit var service: AvailabilityReadService

    @Autowired lateinit var availabilityDao: VoteOptionAvailabilityDao

    @Autowired lateinit var dsl: DSLContext

    private val today = LocalDate.parse("2027-01-01")
    private val now = Instant.parse("2027-01-01T12:00:00Z")
    private val checkedAt = OffsetDateTime.parse("2026-12-31T10:00:00Z")
    private val link = "https://stub.invalid/listing/1?from=2027-07-03&to=2027-07-10"
    private val vote by lazy { vote(user()) }

    private fun checked(
        option: VoteOptions,
        status: AvailabilityStatus?,
        target: String = link,
        site: String = "stub",
        price: StayPrice? = null,
    ) = option.also {
        availabilityDao.insert(
            VoteOptionAvailability(
                voteOptionId = it.id,
                site = site,
                target = target,
                status = status?.name,
                checkedAt = checkedAt.takeIf { status != null },
                nextCheckAt = checkedAt.plusDays(1),
                priceTotal = price?.total,
                priceGuests = price?.guests,
                priceNights = price?.nights,
            ),
        )
    }

    private fun statusOf(
        option: VoteOptions,
        vote: Votes = this.vote,
        today: LocalDate = this.today,
        service: AvailabilityReadService = this.service,
    ) = service.forOptions(vote, listOf(option), today)[option.id]?.status

    private fun serviceWith(
        checker: AvailabilityChecker = StubAvailabilityChecker(),
        recentResults: RecentResults = RecentResults(),
        configure: AvailabilityProperties.() -> Unit = {},
    ) = AvailabilityReadService(
        dsl,
        AvailabilityCheckers(listOf(checker), AvailabilityProperties().apply(configure)),
        recentResults,
        Clock.fixed(now, ZoneOffset.UTC),
    )

    private fun recent(
        status: AvailabilityStatus,
        checkedAt: Instant = now - Duration.ofMinutes(1),
    ) = RecentResults().apply {
        val price = StayPrice(BigDecimal("1005.00"), 4, 7)
        put(AvailabilityResult("stub", link, status, null, price, checkedAt, checkedAt + Duration.ofHours(18)), now)
    }

    @Test
    fun `results are returned per option`() {
        val booked = checked(option(vote, link), AvailabilityStatus.BOOKED)
        val free = checked(option(vote, link), AvailabilityStatus.FREE)
        val unchecked = option(vote, link)

        val result = service.forOptions(vote, listOf(booked, free, unchecked), today)

        assertEquals(setOf(booked.id, free.id), result.keys)
        assertEquals(AvailabilityStatus.BOOKED, result[booked.id]?.status)
        assertEquals(AvailabilityStatus.FREE, result[free.id]?.status)
        assertEquals(checkedAt.toInstant(), result[free.id]?.checkedAt?.toInstant())
    }

    @Test
    fun `the price is returned with the status`() {
        val price = StayPrice(BigDecimal("1047.20"), guests = 4, nights = 5)
        val priced = checked(option(vote, link), AvailabilityStatus.FREE, price = price)
        val guestsUnknown = checked(option(vote, link), AvailabilityStatus.FREE, price = price.copy(guests = null))
        val unpriced = checked(option(vote, link), AvailabilityStatus.FREE)

        val result = service.forOptions(vote, listOf(priced, guestsUnknown, unpriced), today)

        assertEquals(StayPriceDto(BigDecimal("1047.20"), 4, 5), result[priced.id]?.price)
        assertEquals(StayPriceDto(BigDecimal("1047.20"), null, 5), result[guestsUnknown.id]?.price)
        assertEquals(setOf(priced.id, guestsUnknown.id, unpriced.id), result.keys)
        assertEquals(null, result[unpriced.id]?.price)
    }

    @Test
    fun `a link that still means the same target keeps its dot`() {
        val option = checked(option(vote, "$link&tracking=1"), AvailabilityStatus.FREE)

        assertEquals(AvailabilityStatus.FREE, statusOf(option))
    }

    @Test
    fun `no dot before the first check`() {
        assertEquals(null, statusOf(checked(option(vote, link), status = null)))
    }

    @Test
    fun `no dot when the link changed since the check`() {
        val old = "https://stub.invalid/listing/1?from=2027-06-03&to=2027-06-10"

        assertEquals(null, statusOf(checked(option(vote, link), AvailabilityStatus.FREE, target = old)))
        assertEquals(null, statusOf(checked(option(vote, link), AvailabilityStatus.FREE, site = "former")))
    }

    @Test
    fun `no dot for an unsupported site or an option without a link`() {
        val unsupported = "https://other.invalid/listing/1"

        assertEquals(
            null,
            statusOf(checked(option(vote, unsupported), AvailabilityStatus.FREE, target = unsupported)),
        )
        assertEquals(null, statusOf(checked(option(vote), AvailabilityStatus.FREE)))
    }

    @Test
    fun `no dot once the dates in the link are past`() {
        val option = checked(option(vote, link), AvailabilityStatus.FREE)

        assertEquals(AvailabilityStatus.FREE, statusOf(option, today = LocalDate.parse("2027-07-03")))
        assertEquals(null, statusOf(option, today = LocalDate.parse("2027-07-04")))
    }

    @Test
    fun `no dot when the vote is done`() {
        val option = checked(option(vote, link), AvailabilityStatus.FREE)

        assertEquals(null, statusOf(option, vote = vote.copy(done = true)))
    }

    @Test
    fun `no dot when switched off`() {
        val option = checked(option(vote, link), AvailabilityStatus.FREE)

        assertEquals(AvailabilityStatus.FREE, statusOf(option, service = serviceWith()))
        assertEquals(null, statusOf(option, service = serviceWith { enabled = false }))
        assertEquals(null, statusOf(option, service = serviceWith { disabledSites = setOf("stub") }))
    }

    @Test
    fun `an unreachable listing is only shown for sites that ask for it`() {
        val option = checked(option(vote, link), AvailabilityStatus.UNREACHABLE)

        assertEquals(null, statusOf(option))
        assertEquals(
            AvailabilityStatus.UNREACHABLE,
            statusOf(option, service = serviceWith(StubAvailabilityChecker(showUnreachable = true))),
        )
    }

    @Test
    fun `an option without a current result shows that of a recent instant check`() {
        val old = "https://stub.invalid/listing/1?from=2027-06-03&to=2027-06-10"
        val new = option(vote, link)
        val waiting = checked(option(vote, link), status = null)
        val changed = checked(option(vote, link), AvailabilityStatus.BOOKED, target = old)
        val current = checked(option(vote, link), AvailabilityStatus.BOOKED)
        val other = option(vote, old)

        val result =
            serviceWith(recentResults = recent(AvailabilityStatus.FREE))
                .forOptions(vote, listOf(new, waiting, changed, current, other), today)

        assertEquals(setOf(new.id, waiting.id, changed.id, current.id), result.keys)
        listOf(new, waiting, changed).forEach {
            assertEquals(AvailabilityStatus.FREE, result[it.id]?.status)
            assertEquals(StayPriceDto(BigDecimal("1005.00"), 4, 7), result[it.id]?.price)
            assertEquals(now - Duration.ofMinutes(1), result[it.id]?.checkedAt?.toInstant())
        }
        assertEquals(AvailabilityStatus.BOOKED, result[current.id]?.status)
    }

    @Test
    fun `an unreachable or expired result of an instant check is not shown for an option`() {
        val checker = StubAvailabilityChecker(showUnreachable = true)
        val option = option(vote, link)
        val expired = recent(AvailabilityStatus.FREE, checkedAt = now - Duration.ofMinutes(61))

        assertEquals(null, statusOf(option, service = serviceWith(checker, recent(AvailabilityStatus.UNREACHABLE))))
        assertEquals(null, statusOf(option, service = serviceWith(checker, expired)))
    }

    @Test
    fun `the enriched vote carries the availability`() {
        // Without dates, so that the result does not depend on the current date
        val undated = "https://stub.invalid/listing/1"
        checked(
            option(vote, undated),
            AvailabilityStatus.LISTED,
            target = undated,
            price = StayPrice(BigDecimal("1005"), 4, 5),
        )

        mockMvc
            .get("/api/v1/votes/airbnb/enriched/${vote.id}") { header("Remote-User", user().username) }
            .andExpect {
                status { isOk() }
                jsonPath("$.options[0].availability.status") { value("LISTED") }
                jsonPath("$.options[0].availability.price.total") { value(1005.0) }
                jsonPath("$.options[0].availability.price.guests") { value(4) }
                jsonPath("$.options[0].availability.price.nights") { value(5) }
                jsonPath("$.options[0].availability.checkedAt") { exists() }
            }
    }
}
