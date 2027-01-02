package er.codes.saltyvote.scrape.scrapers

import er.codes.saltyvote.scrape.ScrapeStorageProperties
import er.codes.saltyvote.scrape.model.ScrapeDataEvent
import org.junit.jupiter.api.AfterEach
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class NovasolScraperTest {
    private val server = ListingTestServer()
    private val path = "/holidayhome/cli137"

    @AfterEach
    fun stopServer() = server.close()

    private fun scrape(url: String) =
        NovasolScraper(PictureDownloader(ScrapeStorageProperties()), server.client(Duration.ofMillis(500)))
            .scrape(ScrapeDataEvent(url, 1))

    @Test
    fun `reads the house on novasol com whatever the link's country and dates`() {
        server.on(path, body = NovasolFixtures.HOUSE_PAGE)

        val data = scrape("https://www.novasol.at/ferienhaus/labin-cli137?start=03-07-2027&nights=7&adult=4")

        assertEquals("Holiday home Labin", data?.name)
        assertEquals(
            path,
            server.requests
                .single()
                .uri
                .toString(),
        )
    }

    @Test
    fun `a missing house and errors give no data`() {
        server.on(path, status = 404, body = NovasolFixtures.MISSING_PAGE)
        server.on("/holidayhome/cli138", status = 500)

        assertNull(scrape("https://www.novasol.com/p/CLI137"))
        assertNull(scrape("https://www.novasol.com/p/CLI138"))
        assertNull(scrape("https://www.novasol.com/holidayhome/croatia"))
        assertEquals(2, server.requests.size)
    }

    @Test
    fun `a block is told apart from a failure`() {
        server.on(path, status = 202, headers = mapOf("Retry-After" to "60"))

        val block = assertFailsWith<WebsiteBlockedException> { scrape("https://www.novasol.com/p/CLI137") }

        assertEquals("status 202", block.detail)
        assertEquals(Duration.ofSeconds(60), block.retryAfter)
    }
}
