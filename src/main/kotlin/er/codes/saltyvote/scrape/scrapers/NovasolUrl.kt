package er.codes.saltyvote.scrape.scrapers

import java.net.URI
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/**
 * Recognises Novasol links of every country site. They all share the house codes and parameters, only the host and the
 * words in the path differ.
 */
object NovasolUrl : ListingSite {
    /** The id of the website in the availability check */
    const val SITE = "novasol"

    /** How dates are written in links, e.g. 03-07-2027 */
    val DATE_FORMAT: DateTimeFormatter =
        DateTimeFormatter
            .ofPattern(
                "dd-MM-uuuu",
            ).withResolverStyle(ResolverStyle.STRICT)

    /** The page assumes this many adults if the link does not say who travels */
    private const val DEFAULT_ADULTS = 2

    private val HOST =
        Regex(
            """(?:www\.)?(?:novasol\.(?:com|co\.uk|us|dk|de|at|hr|it|no|nl|pl|se)|""" +
                """novasol-vacances\.fr|novasol-vacaciones\.es)""",
        )
    private val PROPERTY_CODE = Regex("""[A-Za-z]{1,3}\d{3,6}""")

    // The formatter alone would also accept years with a sign
    private val DATE = Regex("""\d{2}-\d{2}-\d{4}""")
    private val NIGHTS = Regex("""\d{1,3}""")

    override fun matches(url: String): Boolean = parse(url) != null

    /** The house on www.novasol.com, which serves it whatever the rest of the path says */
    override fun toListingUrl(url: String): String? =
        propertyCode(url)?.let { "https://www.novasol.com/holidayhome/${it.lowercase()}" }

    /** The house code in upper case, e.g. CLI137 of `/holidayhome/labin-cli137`, or null if the link names none */
    fun propertyCode(url: String): String? =
        parse(url)
            ?.path
            ?.trimEnd('/')
            ?.substringAfterLast('/')
            ?.substringAfterLast('-')
            ?.takeIf(PROPERTY_CODE::matches)
            ?.uppercase()

    /** The dates in the link, or null if it does not name a valid arrival and at least one night */
    fun stayDates(url: String): StayDates? {
        val query = parse(url)?.rawQuery ?: return null
        val checkIn =
            queryParameter(query, "start")
                ?.takeIf(DATE::matches)
                ?.let { runCatching { LocalDate.parse(it, DATE_FORMAT) }.getOrNull() }
                ?: return null
        val nights =
            queryParameter(query, "nights")
                ?.takeIf(NIGHTS::matches)
                ?.toLong()
                ?.takeIf { it > 0 }
                ?: return null
        return StayDates(checkIn, checkIn.plusDays(nights))
    }

    /**
     * Who travels according to the link, read like the page does: without adults, there are two. The page also
     * accepts `adults` and `children`.
     */
    fun guests(url: String): StayGuests {
        val query = parse(url)?.rawQuery.orEmpty()

        fun count(
            name: String,
            alias: String = name,
        ) = guestCount(query, name).takeIf { it > 0 } ?: guestCount(query, alias)

        return StayGuests(
            adults = count("adult", "adults").takeIf { it > 0 } ?: DEFAULT_ADULTS,
            children = count("child", "children"),
            infants = count("infant"),
            pets = count("pets"),
        )
    }

    private fun parse(url: String): URI? = parseLink(url, HOST)
}
