package er.codes.saltyvote.vote.controller

import er.codes.saltyvote.jooq.tables.daos.VoteOptionExternalDataDao
import er.codes.saltyvote.jooq.tables.pojos.VoteOptionExternalData
import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.location.model.ScrapedLocation
import er.codes.saltyvote.location.service.LocationService
import er.codes.saltyvote.scrape.model.ScrapeDataEvent
import er.codes.saltyvote.scrape.service.ScrapeRetryService
import er.codes.saltyvote.vote.VoteTestSupport
import er.codes.saltyvote.vote.model.getAirbnbLink
import org.jooq.JSONB
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.web.servlet.put
import java.math.BigDecimal
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Scraping is mocked, so the Airbnb links here are never requested */
class OptionLinkChangeTest : VoteTestSupport() {
    @Autowired lateinit var externalDataDao: VoteOptionExternalDataDao

    @Autowired lateinit var locationService: LocationService

    @Autowired lateinit var scrapeRetryService: ScrapeRetryService

    @Autowired lateinit var events: ApplicationEvents

    private val creator by lazy { user() }
    private val oldLink = "https://www.airbnb.com/rooms/42?check_in=2027-07-03&check_out=2027-07-10"
    private val newDates = "https://www.airbnb.de/rooms/42?check_in=2027-08-07&check_out=2027-08-14"
    private val otherListing = "https://www.airbnb.com/rooms/43?check_in=2027-07-03&check_out=2027-07-10"

    private fun scrapedOption(): VoteOptions {
        val option = option(vote(creator), oldLink)
        externalDataDao.insert(
            VoteOptionExternalData(
                voteOptionId = option.id,
                sourceUrl = oldLink,
                airbnbTitle = "Villa Floris",
                airbnbReviewCount = BigDecimal.ONE,
                airbnbStarRating = BigDecimal.ONE,
                airbnbPictureUrl = "https://example.invalid/p.jpg",
                rawPayload = JSONB.valueOf("{}"),
            ),
        )
        locationService.upsertScraped(option.id!!, ScrapedLocation(45.27, 14.27, "Medveja", "HR", approximate = true))
        return option
    }

    private fun changeLink(
        option: VoteOptions,
        link: String,
    ) = mockMvc
        .put("/api/v1/votes/airbnb/${option.voteId}/options/${option.id}") {
            header("Remote-User", creator.username)
            contentType = MediaType.APPLICATION_JSON
            content = """{"label":"Villa Floris",${optionFields(link)}}"""
        }.andExpect { status { isOk() } }

    private fun scrapeEvents(option: VoteOptions) =
        events.stream(ScrapeDataEvent::class.java).filter { it.voteOptionId == option.id }.toList()

    @Test
    fun `changing only the dates keeps the scraped data`() {
        val option = scrapedOption()
        val before = externalDataDao.fetchByVoteOptionId(option.id!!).single()

        changeLink(option, newDates)

        assertEquals(newDates, voteOptionsDao.fetchOneById(option.id!!)!!.getAirbnbLink())
        assertEquals(before.copy(sourceUrl = newDates), externalDataDao.fetchByVoteOptionId(option.id!!).single())
        assertTrue(locationService.hasLocation(option.id!!))
        assertEquals(emptyList(), scrapeEvents(option))
    }

    @Test
    fun `an option that was never scraped is retried with the new dates`() {
        val option = option(vote(creator), oldLink)
        scrapeRetryService.addFailedScrape(ScrapeDataEvent(oldLink, option.id!!), "timeout")

        changeLink(option, newDates)

        assertEquals(emptyList(), scrapeEvents(option))
        assertFalse(scrapeRetryService.isQueued(option.id!!))
        val retried = scrapeRetryService.getFailedScrapesForRetry().map { it.scrapeDataEvent }
        assertEquals(listOf(ScrapeDataEvent(newDates, option.id!!)), retried.filter { it.voteOptionId == option.id })
    }

    @Test
    fun `a link to another listing is scraped again`() {
        val option = scrapedOption()

        changeLink(option, otherListing)

        assertEquals(emptyList(), externalDataDao.fetchByVoteOptionId(option.id!!))
        assertFalse(locationService.hasLocation(option.id!!))
        assertEquals(listOf(ScrapeDataEvent(otherListing, option.id!!)), scrapeEvents(option))
    }

    @Test
    fun `links that name no Airbnb listing never count as the same listing`() {
        val option = option(vote(creator), "https://example.invalid/house?from=2027-07-03")
        val link = "https://example.invalid/house?from=2027-08-07"

        changeLink(option, link)

        assertEquals(listOf(ScrapeDataEvent(link, option.id!!)), scrapeEvents(option))
    }
}
