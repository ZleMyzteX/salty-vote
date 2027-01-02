package er.codes.saltyvote.scrape.scrapers

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import org.jsoup.nodes.Document

/**
 * Reads the listing that a page describes in its schema.org JSON-LD, as published for search engines.
 * Listings without reviews have no rating, they are reported with a rating and review count of 0.
 */
object ListingJsonLd {
    private val objectMapper = ObjectMapper()
    private val LISTING_TYPES = setOf("VacationRental", "Product")

    /**
     * @param shiftedPin see [ListingMetadata.location]
     * @param pictureUrl turns the URL of the JSON-LD into the one to download
     * @return null if the page describes no listing with a name and a picture
     */
    fun parse(
        document: Document,
        shiftedPin: Boolean,
        pictureUrl: (String) -> String,
    ): ScrapedData? =
        document
            .select("script[type=application/ld+json]")
            .mapNotNull { script -> runCatching { objectMapper.readTree(script.data()) }.getOrNull() }
            .filter { it.path("@type").asText() in LISTING_TYPES }
            .firstNotNullOfOrNull { toScrapedData(it, shiftedPin, pictureUrl) }

    private fun toScrapedData(
        listing: JsonNode,
        shiftedPin: Boolean,
        pictureUrl: (String) -> String,
    ): ScrapedData? {
        val name = listing.path("name").asText().ifBlank { return null }
        val image = listing.path("image").let { if (it.isArray) it.path(0) else it }
        val picture = image.asText().ifBlank { return null }
        val rating = listing.path("aggregateRating")

        return ScrapedData(
            name = name,
            pictureUrl = pictureUrl(picture),
            starRating = rating.path("ratingValue").asDouble(0.0),
            reviewCount = rating.path("ratingCount").asInt(rating.path("reviewCount").asInt(0)),
            location = ListingMetadata.location(listing, shiftedPin),
        )
    }
}
