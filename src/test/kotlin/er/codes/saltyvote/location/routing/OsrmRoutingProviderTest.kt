package er.codes.saltyvote.location.routing

import er.codes.saltyvote.location.TravelProperties
import er.codes.saltyvote.location.geo.GeoPoint
import org.hamcrest.Matchers.anything
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.test.web.client.MockRestServiceServer
import org.springframework.test.web.client.match.MockRestRequestMatchers.header
import org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo
import org.springframework.test.web.client.response.MockRestResponseCreators.withException
import org.springframework.test.web.client.response.MockRestResponseCreators.withStatus
import org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess
import org.springframework.web.client.RestClient
import java.net.SocketTimeoutException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class OsrmRoutingProviderTest {
    private val properties =
        TravelProperties().apply {
            routing.baseUrl = "http://osrm.test"
            http.userAgent = "salty-vote/test"
        }
    private val builder = RestClient.builder()
    private val server = MockRestServiceServer.bindTo(builder).build()
    private val provider = OsrmRoutingProvider(builder, properties)

    private val vienna = GeoPoint(48.2082, 16.3738)
    private val medveja = GeoPoint(45.27, 14.27)

    private fun route() = provider.route(vienna, medveja)

    @Test
    fun `reads distance and duration of the first route, longitude first`() {
        server
            .expect(requestTo("http://osrm.test/route/v1/driving/16.3738,48.2082;14.27,45.27?overview=false"))
            .andExpect(header("User-Agent", "salty-vote/test"))
            .andRespond(
                withSuccess(
                    """{"code":"Ok","routes":[{"distance":472311.4,"duration":17890.2},{"distance":1,"duration":1}]}""",
                    MediaType.APPLICATION_JSON,
                ),
            )

        assertEquals(RouteResult.Found(distanceMeters = 472311, durationSeconds = 17890), route())
        server.verify()
    }

    @Test
    fun `no route, also when sent with an error status`() {
        server
            .expect(requestTo(anything()))
            .andRespond(
                withStatus(HttpStatus.BAD_REQUEST)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body("""{"code":"NoRoute","message":"Impossible route between points"}"""),
            )

        assertEquals(RouteResult.NoRoute, route())
    }

    @Test
    fun `a point far from any road is no route`() {
        server
            .expect(requestTo(anything()))
            .andRespond(withSuccess("""{"code":"NoSegment","routes":[]}""", MediaType.APPLICATION_JSON))

        assertEquals(RouteResult.NoRoute, route())
    }

    @Test
    fun `server errors are errors`() {
        server.expect(requestTo(anything())).andRespond(withStatus(HttpStatus.SERVICE_UNAVAILABLE))

        assertIs<RouteResult.Error>(route())
    }

    @Test
    fun `timeouts are errors`() {
        server.expect(requestTo(anything())).andRespond(withException(SocketTimeoutException()))

        assertIs<RouteResult.Error>(route())
    }

    @Test
    fun `malformed responses are errors`() {
        server.expect(requestTo(anything())).andRespond(withSuccess("""{"code":"Ok"}""", MediaType.APPLICATION_JSON))

        assertIs<RouteResult.Error>(route())
    }
}
