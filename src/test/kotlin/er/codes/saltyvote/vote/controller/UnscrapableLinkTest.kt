package er.codes.saltyvote.vote.controller

import er.codes.saltyvote.availability.AvailabilityReadService
import er.codes.saltyvote.availability.ListingCheckOutcome
import er.codes.saltyvote.availability.ListingCheckService
import er.codes.saltyvote.jooq.tables.daos.VoteOptionExternalDataDao
import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.jooq.tables.pojos.Votes
import er.codes.saltyvote.location.LocationTestSupport
import er.codes.saltyvote.scrape.ScrapeEventHandler
import er.codes.saltyvote.scrape.model.ScrapeDataEvent
import er.codes.saltyvote.scrape.service.ScrapeRetryService
import er.codes.saltyvote.vote.model.getAirbnbLink
import org.jooq.JSONB
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

/** Booking.com links, with the real scrape service: nothing can be requested for them */
@AutoConfigureMockMvc
class UnscrapableLinkTest : LocationTestSupport() {
    @Autowired lateinit var mockMvc: MockMvc

    @Autowired lateinit var externalDataDao: VoteOptionExternalDataDao

    @Autowired lateinit var scrapeRetryService: ScrapeRetryService

    @Autowired lateinit var scrapeEventHandler: ScrapeEventHandler

    @Autowired lateinit var availabilityReadService: AvailabilityReadService

    @Autowired lateinit var listingCheckService: ListingCheckService

    private val creator by lazy { user() }
    private val link = "https://www.booking.com/hotel/at/sacher-wien.html?checkin=2099-07-05&checkout=2099-07-10"
    private val newDates = "https://www.booking.com/hotel/at/sacher-wien.html?checkin=2099-08-02&checkout=2099-08-09"

    private fun fields(link: String) =
        """
        "label":"Sacher","description":"","benefits":"","disadvantages":"","travelTime":1,"totalPrice":1,
        "country":"AT","flightNeeded":false,"airbnbPrice":1,"airbnbLink":"$link"
        """.trimIndent()

    private fun bookingOption(vote: Votes = vote(creator)): VoteOptions =
        VoteOptions(
            voteId = vote.id,
            label = "Sacher",
            createdBy = creator.id,
            data = JSONB.valueOf("{${fields(link)}}"),
        ).also(voteOptionsDao::insert)

    @Test
    fun `it is never queued for a retry`() {
        val option = bookingOption()

        scrapeEventHandler.handleScrapeEvent(ScrapeDataEvent(link, option.id!!)).get()
        val due = scrapeRetryService.getFailedScrapesForRetry(ignoreBackoff = true)

        assertFalse(scrapeRetryService.isQueued(option.id!!))
        assertFalse(due.any { it.scrapeDataEvent.voteOptionId == option.id })
        assertEquals(emptyList(), externalDataDao.fetchByVoteOptionId(option.id!!))
    }

    @Test
    fun `an entry queued for a previous link is dropped`() {
        val option = bookingOption()
        scrapeRetryService.addFailedScrape(ScrapeDataEvent("https://www.airbnb.com/rooms/1", option.id!!), "timeout")

        scrapeRetryService.getFailedScrapesForRetry()

        assertFalse(scrapeRetryService.isQueued(option.id!!))
    }

    @Test
    fun `a change of its dates keeps the option intact`() {
        val option = bookingOption()

        mockMvc
            .put("/api/v1/votes/airbnb/${option.voteId}/options/${option.id}") {
                header("Remote-User", creator.username)
                contentType = MediaType.APPLICATION_JSON
                content = "{${fields(newDates)}}"
            }.andExpect { status { isOk() } }

        val saved = voteOptionsDao.fetchOneById(option.id!!)!!
        assertEquals(newDates, saved.getAirbnbLink())
        assertEquals("Sacher", saved.label)
        assertFalse(scrapeRetryService.isQueued(option.id!!))
    }

    @Test
    fun `a refresh is refused`() {
        val option = bookingOption()

        mockMvc
            .post("/api/v1/votes/airbnb/${option.voteId}/options/${option.id}/rescrape") {
                header("Remote-User", creator.username)
            }.andExpect {
                status {
                    isBadRequest()
                }
            }
    }

    @Test
    fun `there is no dot and nothing to check`() {
        val vote = vote(creator)
        val option = bookingOption(vote)

        val dots = availabilityReadService.forOptions(vote, listOf(option), LocalDate.parse("2027-01-02"))

        assertEquals(emptyMap(), dots)
        assertEquals(ListingCheckOutcome.NOTHING_TO_CHECK, listingCheckService.check(link).outcome)
    }
}
