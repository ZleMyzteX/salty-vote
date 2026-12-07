package er.codes.saltyvote.scrape.scrapers

import java.net.URI

/**
 * Recognises Airbnb links of every country domain (airbnb.com, airbnb.co.uk, airbnb.com.au, airbnb.de, ...).
 */
object AirbnbUrl {
    private val HOST = Regex("""(?:[a-z0-9-]+\.)?airbnb\.(?:com|cat|[a-z]{2}|com?\.[a-z]{2})""")
    private val ROOM_PATH = Regex("""/(?:[a-z-]+/)?rooms/(?:plus/|luxury/)?(\d+)/?""")

    // App share links (/l/abc) and custom host links (/h/my-house), both lead to a listing
    private val ALIAS_PATH = Regex("""/[lh]/[^/]+/?""")

    fun isAirbnb(url: String): Boolean = parse(url) != null

    /**
     * The URL to scrape, or null if the link does not point to a listing.
     * Room links are reduced to their id on airbnb.com: domain, dates and tracking parameters are irrelevant.
     */
    fun toListingUrl(url: String): String? {
        val uri = parse(url) ?: return null
        val path = uri.path.orEmpty()

        ROOM_PATH.matchEntire(path)?.let { return "https://www.airbnb.com/rooms/${it.groupValues[1]}" }

        return if (ALIAS_PATH.matches(path)) "https://${uri.host}${uri.rawPath}" else null
    }

    private fun parse(url: String): URI? =
        runCatching { URI(url.trim()) }
            .getOrNull()
            ?.takeIf { it.scheme?.lowercase() in setOf("http", "https") }
            ?.takeIf { uri -> uri.host?.lowercase()?.let(HOST::matches) == true }
}
