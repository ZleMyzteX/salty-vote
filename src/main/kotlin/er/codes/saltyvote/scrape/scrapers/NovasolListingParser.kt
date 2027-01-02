package er.codes.saltyvote.scrape.scrapers

import org.jsoup.nodes.Document

/**
 * Extracts a holiday home from the JSON-LD of its page. Without it there is no result: everything else on the page
 * would be guessing, and the page of a missing house has headings and pictures too.
 */
object NovasolListingParser {
    // The pin is the house's own, and the picture URL is used as it is
    fun parse(document: Document): ScrapedData? = ListingJsonLd.parse(document, shiftedPin = false) { it }
}
