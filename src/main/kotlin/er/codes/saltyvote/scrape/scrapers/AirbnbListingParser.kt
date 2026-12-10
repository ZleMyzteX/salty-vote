package er.codes.saltyvote.scrape.scrapers

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.jsoup.nodes.Document

/**
 * Extracts listing data from the metadata Airbnb publishes for search engines and link previews.
 * Listings without reviews have no rating, they are reported with a rating and review count of 0.
 */
object AirbnbListingParser {
    private val objectMapper = ObjectMapper()
    private val LISTING_TYPES = setOf("VacationRental", "Product")
    private val OG_RATING = Regex("""★\s*(\d+(?:[.,]\d+)?)""")

    fun parse(document: Document): ScrapedData? {
        val data = parseJsonLd(document) ?: parseOpenGraph(document) ?: return null
        // The JSON-LD does not always carry the address, the link preview title does
        return if (data.city == null) data.copy(city = openGraphCity(document)) else data
    }

    private fun parseJsonLd(document: Document): ScrapedData? =
        document
            .select("script[type=application/ld+json]")
            .mapNotNull { script -> runCatching { objectMapper.readTree(script.data()) }.getOrNull() }
            .filter { it.path("@type").asText() in LISTING_TYPES }
            .firstNotNullOfOrNull(::toScrapedData)

    private fun toScrapedData(listing: JsonNode): ScrapedData? {
        val name = listing.path("name").asText().ifBlank { return null }
        val image = listing.path("image").let { if (it.isArray) it.path(0) else it }
        val pictureUrl = image.asText().ifBlank { return null }
        val rating = listing.path("aggregateRating")
        val coordinates = ListingMetadata.coordinates(listing)

        return ScrapedData(
            name = name,
            // The bare URL is the full-size original
            pictureUrl = if ('?' in pictureUrl) pictureUrl else "$pictureUrl?im_w=1200",
            starRating = rating.path("ratingValue").asDouble(0.0),
            reviewCount = rating.path("ratingCount").asInt(rating.path("reviewCount").asInt(0)),
            latitude = coordinates?.latitude,
            longitude = coordinates?.longitude,
            city = ListingMetadata.city(listing),
            countryCode = ListingMetadata.countryCode(listing),
            locationApproximate = coordinates != null,
        )
    }

    /**
     * The link preview title reads "<type> · <locality> · ★<rating> · <rooms>"; new listings have no rating
     * and some have no locality, so the second segment only counts if it is not the rating.
     */
    private fun openGraphCity(document: Document): String? {
        val title = document.select("meta[property=og:title]").attr("content")
        if (!openGraphIsListing(document)) return null
        return title
            .split('·')
            .getOrNull(1)
            ?.trim()
            ?.takeIf { it.isNotEmpty() && !it.startsWith('★') }
    }

    private fun openGraphIsListing(document: Document) =
        document.select("meta[property=og:type]").attr("content").endsWith(":listing")

    private fun parseOpenGraph(document: Document): ScrapedData? {
        fun meta(property: String) = document.select("meta[property=og:$property]").attr("content")

        // Other pages (home page, search) have OpenGraph tags as well
        if (!openGraphIsListing(document)) return null

        return ScrapedData(
            name = meta("description").ifBlank { return null },
            pictureUrl = meta("image").ifBlank { return null },
            starRating =
                OG_RATING
                    .find(meta("title"))
                    ?.groupValues
                    ?.get(1)
                    ?.replace(',', '.')
                    ?.toDouble() ?: 0.0,
            reviewCount = 0,
        )
    }
}
