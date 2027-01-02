package er.codes.saltyvote.scrape.scrapers

/** Recognises the links of one website */
interface ListingSite {
    fun matches(url: String): Boolean

    /** The same for all links to a listing, whatever their dates; null if the link leads to no listing */
    fun toListingUrl(url: String): String?
}

/** The websites whose links are understood */
object ListingSites {
    private val all: List<ListingSite> = listOf(AirbnbUrl, NovasolUrl, BookingUrl)

    /** The website of the link, null for all others */
    fun of(url: String): ListingSite? = all.firstOrNull { it.matches(url) }

    /** Links to other websites are only the same listing if they are equal */
    fun isSameListing(
        a: String,
        b: String,
    ): Boolean = a == b || listingUrl(a)?.let { it == listingUrl(b) } == true

    private fun listingUrl(url: String) = of(url)?.toListingUrl(url)
}
