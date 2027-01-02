package er.codes.saltyvote.scrape.scrapers

import er.codes.saltyvote.location.model.ScrapedLocation
import org.jsoup.nodes.Document

/**
 * Extracts listing data from the metadata Airbnb publishes for search engines and link previews.
 */
object AirbnbListingParser {
    private val OG_RATING = Regex("""★\s*(\d+(?:[.,]\d+)?)""")

    fun parse(document: Document): ScrapedData? {
        val data = parseJsonLd(document) ?: parseOpenGraph(document) ?: return null
        // The JSON-LD does not always carry the address, the link preview title does
        if (data.location?.city != null) return data
        val city = openGraphCity(document) ?: return data
        return data.copy(location = data.location?.copy(city = city) ?: ScrapedLocation(null, null, city, null, false))
    }

    // The bare URL is the full-size original
    private fun parseJsonLd(document: Document): ScrapedData? =
        ListingJsonLd.parse(document, shiftedPin = true) { if ('?' in it) it else "$it?im_w=1200" }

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
