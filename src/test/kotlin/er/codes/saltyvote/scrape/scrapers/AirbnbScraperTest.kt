package er.codes.saltyvote.scrape.scrapers

import er.codes.saltyvote.scrape.ScrapeStorageProperties
import er.codes.saltyvote.scrape.model.ScrapeDataEvent
import org.junit.jupiter.api.AfterEach
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AirbnbScraperTest {
    private val server = ListingTestServer()

    @AfterEach
    fun stopServer() = server.close()

    private fun scrape(url: String) =
        AirbnbScraper(
            PictureDownloader(ScrapeStorageProperties()),
            server.client(Duration.ofMillis(500)),
        ).scrape(ScrapeDataEvent(url, 1))

    @Test
    fun `reads the listing without its dates and with browser headers`() {
        server.on("/rooms/123", body = ListingTestServer.LISTING_PAGE)

        val data = scrape("https://www.airbnb.de/rooms/123?check_in=2027-07-03&check_out=2027-07-10")

        assertEquals("Villa Floris", data?.name)
        val request = server.requests.single()
        assertEquals("/rooms/123", request.uri.toString())
        assertEquals("en", request.headers["accept-language"])
        assertTrue(request.headers.getValue("user-agent").startsWith("Mozilla/5.0 (Macintosh;"))
    }

    @Test
    fun `failures yield no data`() {
        server.on("/rooms/1", status = 410, body = "gone")
        server.on("/rooms/2", status = 500)
        server.hang("/rooms/3")

        (1..3).forEach { assertNull(scrape("https://www.airbnb.com/rooms/$it")) }
        assertNull(scrape("https://www.airbnb.com/wishlists/123"))
        assertEquals(3, server.requests.size)
    }

    @Test
    fun `a block is told apart from a failure`() {
        listOf(202, 403, 429, 503).forEach { status ->
            server.on(
                "/rooms/$status",
                status,
                "{}",
                mapOf("Content-Type" to "application/json", "Retry-After" to "60"),
            )

            val block = assertFailsWith<WebsiteBlockedException> { scrape("https://www.airbnb.com/rooms/$status") }

            assertEquals("status $status", block.detail)
            assertEquals(Duration.ofSeconds(60), block.retryAfter)
        }
    }
}
