package er.codes.saltyvote.location.routing

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import er.codes.saltyvote.location.TravelProperties
import er.codes.saltyvote.location.geo.GeoPoint
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import kotlin.math.roundToInt

/**
 * Driving routes from an OSRM server: the public demo server by default, or a self-hosted one via
 * `travel.routing.base-url`. The demo server is meant for low volume, hence the caching in the database.
 */
@Component
@ConditionalOnProperty(prefix = "travel.routing", name = ["provider"], havingValue = "osrm", matchIfMissing = true)
class OsrmRoutingProvider(
    restClientBuilder: RestClient.Builder,
    properties: TravelProperties,
) : RoutingProvider {
    private val log = KotlinLogging.logger { }
    private val objectMapper = ObjectMapper()

    override val name = "osrm"

    private val restClient =
        restClientBuilder
            .clone()
            .baseUrl(properties.routing.baseUrl)
            .defaultHeader("User-Agent", properties.http.userAgent)
            .build()

    override fun route(
        from: GeoPoint,
        to: GeoPoint,
    ): RouteResult =
        try {
            restClient
                .get()
                // OSRM wants longitude first; the separators stay in the template so they are not percent-encoded
                .uri(
                    "/route/v1/driving/{fromLon},{fromLat};{toLon},{toLat}?overview=false",
                    from.longitude,
                    from.latitude,
                    to.longitude,
                    to.latitude,
                )
                // OSRM reports "no route" with a 400, so the body is read whatever the status
                .exchange { _, response ->
                    val body = runCatching { objectMapper.readTree(response.body) }.getOrNull()
                    toResult(body, response.statusCode.value())
                } ?: RouteResult.Error("Empty OSRM response")
        } catch (e: Exception) {
            log.warn { "OSRM request failed: ${e.message}" }
            RouteResult.Error(e.message ?: e.javaClass.simpleName)
        }

    private fun toResult(
        body: JsonNode?,
        status: Int,
    ): RouteResult {
        val code = body?.path("code")?.asText()
        if (code in NO_ROUTE_CODES) return RouteResult.NoRoute

        val route = body?.path("routes")?.path(0)
        val distance = route?.path("distance")
        val duration = route?.path("duration")
        if (code != "Ok" || distance?.isNumber != true || duration?.isNumber != true) {
            return RouteResult.Error("Unexpected OSRM response: status $status, code $code")
        }
        return RouteResult.Found(distance.asDouble().roundToInt(), duration.asDouble().roundToInt())
    }

    private companion object {
        // NoSegment: a coordinate is too far from any road to snap onto it
        val NO_ROUTE_CODES = setOf("NoRoute", "NoSegment")
    }
}
