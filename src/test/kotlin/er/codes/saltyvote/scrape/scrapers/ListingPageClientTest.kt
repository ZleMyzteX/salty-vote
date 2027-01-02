package er.codes.saltyvote.scrape.scrapers

import org.junit.jupiter.api.AfterEach
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ListingPageClientTest {
    private val server = ListingTestServer()
    private val client = server.client()
    private val now = Instant.parse("2027-01-15T12:00:00Z")

    @AfterEach
    fun stopServer() = server.close()

    @Test
    fun `the test server stands in for the requested host, also after a redirect`() {
        server.on("/old", status = 302, headers = mapOf("Location" to "/new?a=1"))
        server.on("/new")

        assertEquals("https://www.airbnb.de/new?a=1", client.fetch("https://www.airbnb.de/old").url)
    }

    @Test
    fun `a block status of another website is no block`() {
        // The same server, but under a name that does not stand for the requested host
        server.on("/old", status = 302, headers = mapOf("Location" to "http://localhost:${server.port}/new"))
        server.on("/new", status = 429)

        val page = client.fetch("https://www.airbnb.com/old")

        assertEquals(429, page.status)
        assertNull(page.block(now, AirbnbUrl))
    }

    @Test
    fun `a challenge answered with 202 is a block, even if its body never arrives`() {
        server.stallBody("/challenge", 202)

        val page = server.client(Duration.ofMillis(500)).fetch("https://www.airbnb.com/challenge")

        assertEquals(SiteBlock("status 202", null), page.block(now, AirbnbUrl))
    }

    @Test
    fun `large pages are read completely`() {
        val body = "x".repeat(3 * 1024 * 1024)
        server.on("/large", body = body)

        assertEquals(body.length, client.fetch("https://www.airbnb.com/large").body.length)
    }
}
