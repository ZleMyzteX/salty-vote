package er.codes.saltyvote.location.geocoding

import er.codes.saltyvote.location.TravelProperties
import org.springframework.http.HttpMethod
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.ExpectedCount
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.header
import org.springframework.test.web.client.match.MockRestRequestMatchers.method
import org.springframework.test.web.client.match.MockRestRequestMatchers.queryParam
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withException
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.net.SocketTimeoutException
import java.time.Duration
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class NominatimGeocoderTest {
    private val properties =
        TravelProperties().apply {
            geocoding.baseUrl = "http://nominatim.test"
            http.userAgent = "salty-vote/test (+https://example.org)"
        }
    private val builder = RestClient.builder()
    private val server = MockRestServiceServer.bindTo(builder).build()

    private fun geocoder(minInterval: Duration = Duration.ZERO) = NominatimGeocoder(builder, properties, minInterval)

    private val medveja =
        """
        [{"lat":"45.2706","lon":"14.2681","display_name":"Medveja, Lovran, Croatia",
          "address":{"village":"Medveja","municipality":"Lovran","country":"Hrvatska","country_code":"hr"}},
         {"lat":"44.0","lon":"15.0","display_name":"Somewhere",
          "address":{"country_code":"hr"}}]
        """

    @Test
    fun `returns results with city and country code, sending the configured user agent`() {
        server
            .expect(requestTo(org.hamcrest.Matchers.startsWith("http://nominatim.test/search")))
            .andExpect(method(HttpMethod.GET))
            .andExpect(queryParam("q", "Medveja"))
            .andExpect(queryParam("format", "jsonv2"))
            .andExpect(queryParam("limit", "5"))
            .andExpect(header("User-Agent", "salty-vote/test (+https://example.org)"))
            .andRespond(withSuccess(medveja, MediaType.APPLICATION_JSON))

        val results = geocoder().search("Medveja")

        assertEquals(
            listOf(
                GeocodeResult("Medveja, Lovran, Croatia", 45.2706, 14.2681, "Medveja", "HR"),
                GeocodeResult("Somewhere", 44.0, 15.0, null, "HR"),
            ),
            results,
        )
        server.verify()
    }

    @Test
    fun `restricts the search to a country when one is given`() {
        server
            .expect(queryParam("countrycodes", "hr"))
            .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON))

        assertEquals(emptyList(), geocoder().search("Medveja", countryCode = "HR"))
        server.verify()
    }

    @Test
    fun `caches by normalised query`() {
        server
            .expect(ExpectedCount.once(), queryParam("q", "Medveja"))
            .andRespond(withSuccess(medveja, MediaType.APPLICATION_JSON))

        val geocoder = geocoder()
        val first = geocoder.search("Medveja")
        val second = geocoder.search("  medveja ")

        assertEquals(first, second)
        server.verify()
    }

    @Test
    fun `waits between requests`() {
        server
            .expect(ExpectedCount.twice(), requestTo(org.hamcrest.Matchers.startsWith("http://nominatim.test")))
            .andRespond(withSuccess("[]", MediaType.APPLICATION_JSON))

        val geocoder = geocoder(minInterval = Duration.ofMillis(300))
        val started = System.nanoTime()
        geocoder.search("first")
        geocoder.search("second")

        assertTrue(Duration.ofNanos(System.nanoTime() - started) >= Duration.ofMillis(300))
    }

    @Test
    fun `server errors make the geocoder unavailable`() {
        server.expect(requestTo(org.hamcrest.Matchers.anything())).andRespond(withStatus(HttpStatus.BAD_GATEWAY))

        assertFailsWith<GeocodingUnavailableException> { geocoder().search("Medveja") }
    }

    @Test
    fun `timeouts make the geocoder unavailable`() {
        server.expect(requestTo(org.hamcrest.Matchers.anything())).andRespond(withException(SocketTimeoutException()))

        assertFailsWith<GeocodingUnavailableException> { geocoder().search("Medveja") }
    }

    @Test
    fun `malformed responses make the geocoder unavailable and are not cached`() {
        server
            .expect(ExpectedCount.twice(), requestTo(org.hamcrest.Matchers.anything()))
            .andRespond(withSuccess("<html>", MediaType.APPLICATION_JSON))

        val geocoder = geocoder()
        assertFailsWith<GeocodingUnavailableException> { geocoder.search("Medveja") }
        assertFailsWith<GeocodingUnavailableException> { geocoder.search("Medveja") }
        server.verify()
    }
}
