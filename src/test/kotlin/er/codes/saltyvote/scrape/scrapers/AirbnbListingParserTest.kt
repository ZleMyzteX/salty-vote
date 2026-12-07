package er.codes.saltyvote.scrape.scrapers

import org.jsoup.Jsoup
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

    @Test
    fun `reads json-ld`() {
        val rating = ""","aggregateRating":{"@type":"AggregateRating","ratingValue":4.94,"ratingCount":"16"}"""

        assertEquals(
            ScrapedData("Villa Floris", "https://img/1.jpeg?im_w=1200", 4.94, 16),
            parse(openGraph + jsonLd(rating)),
        )
    }

    @Test
    fun `new listings have no rating`() {
        assertEquals(ScrapedData("Villa Floris", "https://img/1.jpeg?im_w=1200", 0.0, 0), parse(jsonLd()))
    }

    @Test
    fun `falls back to open graph`() {
        val expected = ScrapedData("Villa Floris", "https://img/og.jpeg?im_w=720&quality=70", 4.9, 0)

        assertEquals(expected, parse(openGraph))
        assertEquals(expected, parse("""<script type="application/ld+json">{broken</script>$openGraph"""))
    }

    @Test
    fun `ignores pages that are not a listing`() {
        assertNull(parse("<title>Access denied</title>"))
        assertNull(parse(openGraph.replace("airbedandbreakfast:listing", "website")))
    }
}
