package er.codes.saltyvote.scrape.service

import com.fasterxml.jackson.databind.ObjectMapper
import er.codes.saltyvote.availability.AvailabilityCheckService
import er.codes.saltyvote.availability.CheckResult
import er.codes.saltyvote.jooq.tables.daos.LocalPictureStoreDao
import er.codes.saltyvote.jooq.tables.daos.VoteOptionExternalDataDao
import er.codes.saltyvote.location.service.LocationService
import er.codes.saltyvote.scrape.ScrapeStorageProperties
import er.codes.saltyvote.scrape.model.ScrapeDataEvent
import er.codes.saltyvote.scrape.scrapers.AirbnbScraper
import er.codes.saltyvote.scrape.scrapers.ListingTestServer
import er.codes.saltyvote.scrape.scrapers.PictureDownloader
import er.codes.saltyvote.scrape.scrapers.ScrapedData
import er.codes.saltyvote.scrape.scrapers.ScraperStrategy
import org.junit.jupiter.api.AfterEach
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.io.File
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ScrapeDuringPauseTest {
    private val server = ListingTestServer()
    private val checks = mock(AvailabilityCheckService::class.java)
    private val pauseEnd = Instant.parse("2027-01-02T12:00:00Z")

    private val otherSite =
        object : ScraperStrategy {
            var scrapes = 0

            override fun canHandle(url: String) = "other.invalid" in url

            override fun scrape(event: ScrapeDataEvent): ScrapedData? = null.also { scrapes++ }

            override fun retryPictureDownload(
                voteOptionId: Long,
                pictureUrl: String,
            ): File? = null
        }

    private val service =
        ScrapeService(
            ObjectMapper(),
            mock(VoteOptionExternalDataDao::class.java),
            mock(LocalPictureStoreDao::class.java),
            listOf(AirbnbScraper(PictureDownloader(ScrapeStorageProperties()), server.client()), otherSite),
            mock(LocationService::class.java),
            checks,
        )

    @AfterEach
    fun stop() = server.close()

    @Test
    fun `no listing page is requested while the website is paused`() {
        `when`(checks.pausedUntil("airbnb")).thenReturn(pauseEnd)

        val result = service.scrape(ScrapeDataEvent("https://www.airbnb.at/rooms/123?adults=2", 1))

        assertEquals(pauseEnd, result.postponedUntil)
        assertEquals(0, server.requests.size)
    }

    @Test
    fun `without a pause the page is requested`() {
        val result = service.scrape(ScrapeDataEvent("https://www.airbnb.at/rooms/123", 1))

        assertNull(result.postponedUntil)
        assertEquals(1, server.requests.size)
    }

    @Test
    fun `a block while scraping pauses the website`() {
        server.on("/rooms/123", 429, headers = mapOf("Retry-After" to "60"))
        val blocked = CheckResult.Blocked("status 429", Duration.ofSeconds(60))
        `when`(checks.reportBlock("airbnb", blocked)).thenReturn(pauseEnd)

        val result = service.scrape(ScrapeDataEvent("https://www.airbnb.at/rooms/123", 1))

        assertEquals(pauseEnd, result.postponedUntil)
        assertEquals(1, server.requests.size)
    }

    @Test
    fun `other websites are not affected`() {
        `when`(checks.pausedUntil("airbnb")).thenReturn(pauseEnd)

        service.scrape(ScrapeDataEvent("https://other.invalid/1", 1))

        assertEquals(1, otherSite.scrapes)
    }
}
