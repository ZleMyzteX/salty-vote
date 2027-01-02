package er.codes.saltyvote.vote

import er.codes.saltyvote.availability.StubAvailabilityChecker
import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.jooq.tables.pojos.Votes
import er.codes.saltyvote.location.LocationTestSupport
import er.codes.saltyvote.scrape.service.ScrapeService
import org.jooq.JSONB
import org.junit.jupiter.api.BeforeEach
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.test.context.event.RecordApplicationEvents
import org.springframework.test.web.servlet.MockMvc

/**
 * Tests of votes through the API. Scraping is mocked because some of them need real-looking Airbnb links, which the
 * event handler and the retry scheduler would otherwise request.
 */
@AutoConfigureMockMvc
@RecordApplicationEvents
@Import(VoteTestSupport.StubChecker::class)
abstract class VoteTestSupport : LocationTestSupport() {
    @Autowired lateinit var mockMvc: MockMvc

    @MockitoBean lateinit var scrapeService: ScrapeService

    @BeforeEach
    fun everyLinkCanBeScraped() {
        `when`(scrapeService.canScrape(anyString())).thenReturn(true)
    }

    fun option(
        vote: Votes,
        link: String,
    ): VoteOptions =
        VoteOptions(
            voteId = vote.id,
            label = "Villa Floris",
            createdBy = vote.creatorId,
            data = JSONB.valueOf("{${optionFields(link)}}"),
        ).also(voteOptionsDao::insert)

    fun optionFields(link: String) =
        """
        "description":"","benefits":"","disadvantages":"","travelTime":1,"totalPrice":1,"country":"HR",
        "flightNeeded":false,"airbnbPrice":1,"airbnbLink":"$link"
        """.trimIndent()

    @TestConfiguration(proxyBeanMethods = false)
    class StubChecker {
        @Bean
        fun stubAvailabilityChecker() = StubAvailabilityChecker()
    }
}
