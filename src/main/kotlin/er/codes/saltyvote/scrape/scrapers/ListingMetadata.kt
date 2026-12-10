package er.codes.saltyvote.scrape.scrapers

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import er.codes.saltyvote.location.geo.GeoPoint
import org.jsoup.nodes.Document

/**
 * Location parts of a listing page's metadata. Coordinates come as a pair or not at all.
 */
data class ListingLocation(
    val latitude: Double?,
    val longitude: Double?,
    val city: String?,
    val countryCode: String?,
)

/**
 * Reads the location parts of schema.org JSON-LD (as used by listing pages for search engines).
 */
object ListingMetadata {
    private val objectMapper = ObjectMapper()
    private val COUNTRY_CODE = Regex("[A-Za-z]{2}")

    /**
     * The first JSON-LD node on the page that has coordinates or a locality, null if there is none.
     */
    fun locate(document: Document): ListingLocation? =
        document
            .select("script[type=application/ld+json]")
            .mapNotNull { script -> runCatching { objectMapper.readTree(script.data()) }.getOrNull() }
            .flatMap(::nodes)
            .firstNotNullOfOrNull { node ->
                val coordinates = coordinates(node)
                val city = city(node)
                if (coordinates == null && city == null) {
                    null
                } else {
                    ListingLocation(coordinates?.latitude, coordinates?.longitude, city, countryCode(node))
                }
            }

    // A script may hold one node, an array of nodes or a {"@graph": [...]} wrapper
    private fun nodes(root: JsonNode): List<JsonNode> =
        when {
            root.isArray -> root.flatMap(::nodes)
            root.has("@graph") -> nodes(root.path("@graph"))
            root.isObject -> listOf(root)
            else -> emptyList()
        }

    /**
     * Coordinates from `latitude`/`longitude` on the node itself or in its `geo` object, null when absent or invalid.
     */
    fun coordinates(node: JsonNode): GeoPoint? =
        sequenceOf(node, node.path("geo")).firstNotNullOfOrNull { candidate ->
            val latitude = number(candidate.path("latitude")) ?: return@firstNotNullOfOrNull null
            val longitude = number(candidate.path("longitude")) ?: return@firstNotNullOfOrNull null
            if (GeoPoint.isValid(latitude, longitude)) GeoPoint(latitude, longitude) else null
        }

    fun city(node: JsonNode): String? = text(node.path("address").path("addressLocality"))

    /**
     * Only two-letter codes: a country name would need a lookup table, and the geocoder can do without it.
     */
    fun countryCode(node: JsonNode): String? {
        val country = node.path("address").path("addressCountry")
        val value = text(country) ?: text(country.path("name"))
        return value?.takeIf(COUNTRY_CODE::matches)?.uppercase()
    }

    // Sites write numbers as JSON numbers or as strings
    private fun number(node: JsonNode): Double? =
        when {
            node.isNumber -> node.asDouble()
            node.isTextual -> node.asText().trim().toDoubleOrNull()
            else -> null
        }

    private fun text(node: JsonNode): String? =
        node
            .takeIf { it.isTextual }
            ?.asText()
            ?.trim()
            ?.ifBlank { null }
}
