package er.codes.saltyvote.scrape.scrapers

import er.codes.saltyvote.location.model.ScrapedLocation
import org.jsoup.Jsoup
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AirbnbListingParserTest {
    private val openGraph =
        """
        <meta property="og:type" content="airbedandbreakfast:listing"/>
        <meta property="og:title" content="Villa · Medveja · ★4,9 · 5 Schlafzimmer"/>
        <meta property="og:description" content="Villa Floris"/>
        <meta property="og:image" content="https://img/og.jpeg?im_w=720&amp;quality=70"/>
        """

    private fun jsonLd(rating: String = "") =
        """
        <script type="application/ld+json">
        {"@type":"VacationRental","name":"Villa Floris","image":["https://img/1.jpeg","https://img/2.jpeg"]$rating}
        </script>
        """

    private fun parse(html: String) = AirbnbListingParser.parse(Jsoup.parse(html))

    private fun location(html: String) =
        parse(html)!!.location.let {
            listOf(
                it?.latitude,
                it?.longitude,
                it?.city,
                it?.countryCode,
                it?.approximate ?: false,
            )
        }

    private val medveja = ScrapedLocation(null, null, "Medveja", null, false)

    @Test
    fun `reads json-ld`() {
        val rating = ""","aggregateRating":{"@type":"AggregateRating","ratingValue":4.94,"ratingCount":"16"}"""

        assertEquals(
            ScrapedData("Villa Floris", "https://img/1.jpeg?im_w=1200", 4.94, 16, location = medveja),
            parse(openGraph + jsonLd(rating)),
        )
    }

    @Test
    fun `new listings have no rating`() {
        assertEquals(ScrapedData("Villa Floris", "https://img/1.jpeg?im_w=1200", 0.0, 0), parse(jsonLd()))
    }

    @Test
    fun `falls back to open graph`() {
        val expected =
            ScrapedData("Villa Floris", "https://img/og.jpeg?im_w=720&quality=70", 4.9, 0, location = medveja)

        assertEquals(expected, parse(openGraph))
        assertEquals(expected, parse("""<script type="application/ld+json">{broken</script>$openGraph"""))
    }

    @Test
    fun `ignores pages that are not a listing`() {
        assertNull(parse("<title>Access denied</title>"))
        assertNull(parse(openGraph.replace("airbedandbreakfast:listing", "website")))
    }

    @Test
    fun `reads coordinates and address from json-ld`() {
        val address =
            ""","latitude":45.2712,"longitude":14.2698,""" +
                """"address":{"@type":"PostalAddress","addressLocality":"Lovran","addressCountry":"hr"}"""

        assertEquals(listOf(45.2712, 14.2698, "Lovran", "HR", true), location(openGraph + jsonLd(address)))
    }

    @Test
    fun `reads coordinates from a json-ld geo object`() {
        val geo = ""","geo":{"@type":"GeoCoordinates","latitude":"45.27","longitude":"14.27"}"""

        assertEquals(listOf(45.27, 14.27, null, null, true), location(jsonLd(geo)))
    }

    @Test
    fun `takes the city from the open graph title when json-ld has none`() {
        assertEquals(listOf(null, null, "Medveja", null, false), location(openGraph))
    }

    @Test
    fun `a title without a locality yields no city`() {
        val ratingOnly = openGraph.replace("Villa · Medveja · ★4,9", "Villa · ★4,9")

        assertEquals(listOf(null, null, null, null, false), location(ratingOnly))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            ""","latitude":"abc","longitude":14.27""",
            ""","latitude":123.0,"longitude":14.27""",
            ""","latitude":45.27""",
            ""","geo":"45.27,14.27"""",
        ],
    )
    fun `ignores malformed coordinates`(geo: String) {
        assertEquals(listOf(null, null, null, null, false), location(jsonLd(geo)))
    }

    @Test
    fun `country names are not taken for country codes`() {
        val address = ""","address":{"addressLocality":"Lovran","addressCountry":"Croatia"}"""

        assertEquals(listOf(null, null, "Lovran", null, false), location(jsonLd(address)))
    }
}
