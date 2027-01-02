package er.codes.saltyvote.scrape.scrapers

import er.codes.saltyvote.location.model.ScrapedLocation
import org.jsoup.Jsoup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NovasolListingParserTest {
    private fun parse(html: String) = NovasolListingParser.parse(Jsoup.parse(html))

    @Test
    fun `reads the house with its coordinates given as strings`() {
        val expected =
            ScrapedData(
                name = "Holiday home Labin",
                pictureUrl = "https://img.invalid/cli137.jpg",
                starRating = 4.6,
                reviewCount = 12,
                location = ScrapedLocation(45.0812, 14.1254, null, null, approximate = false),
            )

        assertEquals(expected, parse(NovasolFixtures.HOUSE_PAGE))
    }

    @Test
    fun `the page of a missing house gives nothing`() {
        assertNull(parse(NovasolFixtures.MISSING_PAGE))
    }
}
