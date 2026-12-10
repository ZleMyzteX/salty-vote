package er.codes.saltyvote.location.geocoding

import com.fasterxml.jackson.databind.JsonNode
import er.codes.saltyvote.location.TravelProperties
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import java.time.Duration
import java.time.Instant

/**
 * Geocoding with OpenStreetMap's Nominatim.
 * Its usage policy asks for at most one request per second, an identifying User-Agent and cached results:
 * all requests of the application go through this one instance, which enforces all three.
 */
@Component
class NominatimGeocoder(
    restClientBuilder: RestClient.Builder,
    properties: TravelProperties,
    private val minInterval: Duration = Duration.ofMillis(1100),
) : Geocoder {
    private val log = KotlinLogging.logger { }

    private val restClient =
        restClientBuilder
            .clone()
            .baseUrl(properties.geocoding.baseUrl)
            .defaultHeader("User-Agent", properties.http.userAgent)
            .build()

    private val throttleLock = Any()
    private var lastRequest = Instant.EPOCH

    // Losing the cache on restart is fine at this volume
    private val cache =
        object : LinkedHashMap<String, CachedResult>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CachedResult>) =
                size > MAX_CACHE_ENTRIES
        }

    override fun search(
        query: String,
        countryCode: String?,
    ): List<GeocodeResult> {
        val key = "${query.trim().lowercase().replace(WHITESPACE, " ")}|${countryCode?.lowercase().orEmpty()}"
        cached(key)?.let { return it }

        return synchronized(throttleLock) {
            // A caller queued before this one may have searched the same text
            cached(key) ?: throttled { request(query.trim(), countryCode) }.also { results ->
                synchronized(cache) { cache[key] = CachedResult(results, Instant.now()) }
            }
        }
    }

    private fun cached(key: String): List<GeocodeResult>? =
        synchronized(cache) {
            val entry = cache[key] ?: return null
            if (entry.storedAt.plus(CACHE_TTL).isBefore(Instant.now())) {
                cache.remove(key)
                null
            } else {
                entry.results
            }
        }

    // Holding the lock during the request is the point: requests never overlap and keep their distance
    private fun <T> throttled(block: () -> T): T =
        synchronized(throttleLock) {
            val wait = Duration.between(Instant.now(), lastRequest.plus(minInterval))
            if (!wait.isNegative) Thread.sleep(wait.toMillis())
            try {
                block()
            } finally {
                lastRequest = Instant.now()
            }
        }

    private fun request(
        query: String,
        countryCode: String?,
    ): List<GeocodeResult> {
        val body =
            try {
                restClient
                    .get()
                    .uri { uri ->
                        uri
                            .path("/search")
                            .queryParam("q", query)
                            .queryParam("format", "jsonv2")
                            .queryParam("addressdetails", 1)
                            .queryParam("limit", MAX_RESULTS)
                            .apply { countryCode?.let { queryParam("countrycodes", it.lowercase()) } }
                            .build()
                    }.retrieve()
                    .body(JsonNode::class.java)
            } catch (e: RestClientException) {
                log.warn { "Nominatim request failed: ${e.message}" }
                throw GeocodingUnavailableException("Geocoding service unavailable", e)
            }

        if (body == null || !body.isArray) {
            throw GeocodingUnavailableException("Unexpected geocoding response")
        }
        return body.mapNotNull(::toResult)
    }

    private fun toResult(node: JsonNode): GeocodeResult? {
        val latitude = node.path("lat").asText().toDoubleOrNull() ?: return null
        val longitude = node.path("lon").asText().toDoubleOrNull() ?: return null
        val address = node.path("address")
        return GeocodeResult(
            displayName = node.path("display_name").asText().ifBlank { return null },
            latitude = latitude,
            longitude = longitude,
            city = CITY_FIELDS.firstNotNullOfOrNull { field -> address.path(field).asText().ifBlank { null } },
            countryCode =
                address
                    .path("country_code")
                    .asText()
                    .ifBlank { null }
                    ?.uppercase(),
        )
    }

    private data class CachedResult(
        val results: List<GeocodeResult>,
        val storedAt: Instant,
    )

    private companion object {
        const val MAX_RESULTS = 5
        const val MAX_CACHE_ENTRIES = 1000
        val CACHE_TTL: Duration = Duration.ofDays(30)
        val WHITESPACE = Regex("\\s+")

        // Nominatim names the settlement after its size
        val CITY_FIELDS = listOf("city", "town", "village", "hamlet", "municipality")
    }
}
