package er.codes.saltyvote.scrape.scrapers

/**
 * Recognises Booking.com links. Booking answers requests with a bot challenge, so nothing is ever requested there:
 * links are only compared.
 */
object BookingUrl : ListingSite {
    private val HOST = Regex("""(?:[a-z0-9-]+\.)*booking\.com""")
    private val HOTEL_PATH = Regex("""/hotel/[a-z]{2}/[^/]+\.html""")

    override fun matches(url: String): Boolean = parseLink(url, HOST) != null

    /**
     * Host and path of a hotel page, without dates and other parameters. Null for all other links, which may still
     * lead to a listing: not all of Booking's formats are known.
     */
    override fun toListingUrl(url: String): String? {
        val uri = parseLink(url, HOST) ?: return null
        if (!HOTEL_PATH.matches(uri.path.orEmpty())) return null
        return "https://${uri.host.lowercase()}${uri.rawPath}"
    }
}
