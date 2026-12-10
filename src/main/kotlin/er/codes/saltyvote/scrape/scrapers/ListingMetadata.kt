package er.codes.saltyvote.scrape.scrapers

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import er.codes.saltyvote.location.geo.CountryCode
import er.codes.saltyvote.location.geo.GeoPoint
import er.codes.saltyvote.location.model.ScrapedLocation
import org.jsoup.nodes.Document

/**
 * Reads the location parts of schema.org JSON-LD (as used by listing pages for search engines).
 */
object ListingMetadata {
    private val objectMapper = ObjectMapper()

    /**
     * The first JSON-LD node on the page that has coordinates or a locality, null if there is none.
     */
    fun locate(document: Document): ScrapedLocation? =
        document
            .select("script[type=application/ld+json]")
            .mapNotNull { script -> runCatching { objectMapper.readTree(script.data()) }.getOrNull() }
            .flatMap(::nodes)
            .firstNotNullOfOrNull { node ->
                location(node, shiftedPin = false)?.takeIf { it.latitude != null || it.city != null }
            }

    /**
     * The node's coordinates and address, null if it has none of them.
     * @param shiftedPin the site deliberately moves the pin (Airbnb does, by a few hundred metres)
     */
    fun location(
        node: JsonNode,
        shiftedPin: Boolean,
    ): ScrapedLocation? {
        val coordinates = coordinates(node)
        val city = city(node)
        val countryCode = countryCode(node)
        if (coordinates == null && city == null && countryCode == null) return null
        return ScrapedLocation(
            latitude = coordinates?.latitude,
            longitude = coordinates?.longitude,
            city = city,
            countryCode = countryCode,
            approximate = shiftedPin && coordinates != null,
        )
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
    private fun coordinates(node: JsonNode): GeoPoint? =
        sequenceOf(node, node.path("geo")).firstNotNullOfOrNull { candidate ->
            val latitude = number(candidate.path("latitude")) ?: return@firstNotNullOfOrNull null
            val longitude = number(candidate.path("longitude")) ?: return@firstNotNullOfOrNull null
            if (GeoPoint.isValid(latitude, longitude)) GeoPoint(latitude, longitude) else null
        }

    private fun city(node: JsonNode): String? = text(node.path("address").path("addressLocality"))

    /**
     * Only two-letter codes: a country name would need a lookup table, and the geocoder can do without it.
     */
    private fun countryCode(node: JsonNode): String? {
        val country = node.path("address").path("addressCountry")
        return CountryCode.normalize(text(country) ?: text(country.path("name")))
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
