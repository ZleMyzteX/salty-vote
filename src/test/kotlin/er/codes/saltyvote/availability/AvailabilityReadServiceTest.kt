package er.codes.saltyvote.availability

import er.codes.saltyvote.jooq.tables.daos.VoteOptionAvailabilityDao
import er.codes.saltyvote.jooq.tables.pojos.VoteOptionAvailability
import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.jooq.tables.pojos.Votes
import er.codes.saltyvote.vote.VoteTestSupport
import org.jooq.DSLContext
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.get
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class AvailabilityReadServiceTest : VoteTestSupport() {
    @Autowired lateinit var service: AvailabilityReadService

    @Autowired lateinit var availabilityDao: VoteOptionAvailabilityDao

    @Autowired lateinit var dsl: DSLContext

    private val today = LocalDate.parse("2027-01-01")
    private val checkedAt = OffsetDateTime.parse("2026-12-31T10:00:00Z")
    private val link = "https://stub.invalid/listing/1?from=2027-07-03&to=2027-07-10"
    private val vote by lazy { vote(user()) }

    private fun checked(
        option: VoteOptions,
        status: AvailabilityStatus?,
        target: String = link,
        site: String = "stub",
    ) = option.also {
        availabilityDao.insert(
            VoteOptionAvailability(
                voteOptionId = it.id,
                site = site,
                target = target,
                status = status?.name,
                checkedAt = checkedAt.takeIf { status != null },
                nextCheckAt = checkedAt.plusDays(1),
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
        configure: AvailabilityProperties.() -> Unit = {},
    ) = AvailabilityReadService(
        dsl,
        AvailabilityCheckers(listOf(checker), AvailabilityProperties().apply(configure)),
    )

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
    fun `the enriched vote carries the availability`() {
        // Without dates, so that the result does not depend on the current date
        val undated = "https://stub.invalid/listing/1"
        checked(option(vote, undated), AvailabilityStatus.LISTED, target = undated)

        mockMvc
            .get("/api/v1/votes/airbnb/enriched/${vote.id}") { header("Remote-User", user().username) }
            .andExpect {
                status { isOk() }
                jsonPath("$.options[0].availability.status") { value("LISTED") }
                jsonPath("$.options[0].availability.checkedAt") { exists() }
            }
    }
}
