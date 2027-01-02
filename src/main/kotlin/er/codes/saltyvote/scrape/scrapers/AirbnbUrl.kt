package er.codes.saltyvote.scrape.scrapers

import java.net.URI
import java.net.URLDecoder
import java.time.LocalDate

/** The dates of a stay, [checkOut] is always after [checkIn] */
data class StayDates(
    val checkIn: LocalDate,
    val checkOut: LocalDate,
)

/** Who travels, according to a link. There is always at least one adult. */
data class StayGuests(
    val adults: Int,
    val children: Int = 0,
    val infants: Int = 0,
    val pets: Int = 0,
) {
    /** Those who count as guests on Airbnb: infants and pets do not */
    val count: Int get() = adults + children
}

/**
 * Recognises Airbnb links of every country domain (airbnb.com, airbnb.co.uk, airbnb.com.au, airbnb.de, ...).
 */
object AirbnbUrl : ListingSite {
    /** The id of the website in the availability check */
    const val SITE = "airbnb"

    private val HOST = Regex("""(?:[a-z0-9-]+\.)?airbnb\.(?:com|cat|[a-z]{2}|com?\.[a-z]{2})""")
    private val ROOM_PATH = Regex("""/(?:[a-z-]+/)?rooms/(?:plus/|luxury/)?(\d+)/?""")

    // Stricter than LocalDate.parse, which also accepts years like +12027
    private val ISO_DATE = Regex("""\d{4}-\d{2}-\d{2}""")

    private val GUEST_COUNT = Regex("""\d{1,2}""")

    // Far above any group that shares one listing here. More is a typo
    private const val MAX_GUEST_COUNT = 50

    // App share links (/l/abc) and custom host links (/h/my-house), both lead to a listing
    private val ALIAS_PATH = Regex("""/[lh]/[^/]+/?""")

    fun isAirbnb(url: String): Boolean = parse(url) != null

    override fun matches(url: String): Boolean = isAirbnb(url)

    /**
     * The URL to scrape, or null if the link does not point to a listing.
     * Room links are reduced to their id on airbnb.com: domain, dates and tracking parameters are irrelevant.
     */
    override fun toListingUrl(url: String): String? {
        val uri = parse(url) ?: return null
        val path = uri.path.orEmpty()

        roomId(uri)?.let { return "https://www.airbnb.com/rooms/$it" }

        return if (ALIAS_PATH.matches(path)) "https://${uri.host}${uri.rawPath}" else null
    }

    /** The listing's id, or null for all other links, including share links */
    fun roomId(url: String): String? = parse(url)?.let(::roomId)

    /** The dates in the link, or null if they are not a valid pair of arrival and later departure */
    fun stayDates(url: String): StayDates? {
        val query = parse(url)?.rawQuery ?: return null
        val checkIn = date(query, "check_in") ?: return null
        val checkOut = date(query, "check_out") ?: return null
        return if (checkOut > checkIn) StayDates(checkIn, checkOut) else null
    }

    /**
     * The guests in the link, or null if it does not say who travels, which means without at least one adult.
     * Other invalid or absurd values count as missing. The older `guests` parameter is not read, because it is unknown
     * how Airbnb interprets it.
     */
    fun guests(url: String): StayGuests? {
        val query = parse(url)?.rawQuery ?: return null
        val adults = guestCount(query, "adults").takeIf { it > 0 } ?: return null
        return StayGuests(
            adults,
            children = guestCount(query, "children"),
            infants = guestCount(query, "infants"),
            pets = guestCount(query, "pets"),
        )
    }

    private fun roomId(uri: URI): String? = ROOM_PATH.matchEntire(uri.path.orEmpty())?.groupValues?.get(1)

    private fun date(
        rawQuery: String,
        name: String,
    ): LocalDate? =
        parameter(rawQuery, name)
            ?.takeIf(ISO_DATE::matches)
            ?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

    private fun guestCount(
        rawQuery: String,
        name: String,
    ): Int =
        parameter(rawQuery, name)
            ?.takeIf(GUEST_COUNT::matches)
            ?.toInt()
            ?.takeIf { it <= MAX_GUEST_COUNT }
            ?: 0

    private fun parameter(
        rawQuery: String,
        name: String,
    ): String? =
        rawQuery
            .split('&')
            .firstOrNull { it.substringBefore('=') == name }
            ?.let { URLDecoder.decode(it.substringAfter('=', ""), Charsets.UTF_8) }

    private fun parse(url: String): URI? =
        runCatching { URI(url.trim()) }
            .getOrNull()
            ?.takeIf { it.scheme?.lowercase() in setOf("http", "https") }
            ?.takeIf { uri -> uri.host?.lowercase()?.let(HOST::matches) == true }
}
