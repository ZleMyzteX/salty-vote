package er.codes.saltyvote.scrape.scrapers

import er.codes.saltyvote.location.model.ScrapedLocation
import org.jsoup.Jsoup
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ListingMetadataTest {
    private fun locate(vararg jsonLd: String) =
        ListingMetadata.locate(
            Jsoup.parse(jsonLd.joinToString("") { """<script type="application/ld+json">$it</script>""" }),
        )

    @Test
    fun `finds the location in any json-ld node, including graphs`() {
        val breadcrumbs = """{"@type":"BreadcrumbList","itemListElement":[]}"""
        val house =
            """{"@graph":[{"@type":"Organization","name":"x"},""" +
                """{"@type":"House","geo":{"latitude":55.1,"longitude":8.5},""" +
                """"address":{"addressLocality":"Rømø","addressCountry":"DK"}}]}"""

        assertEquals(ScrapedLocation(55.1, 8.5, "Rømø", "DK", false), locate("{broken", breadcrumbs, house))
    }

    @Test
    fun `an address without coordinates still counts`() {
        val house = """[{"@type":"House","address":{"addressLocality":"Rømø"}}]"""

        assertEquals(ScrapedLocation(null, null, "Rømø", null, false), locate(house))
    }

    @Test
    fun `no location metadata yields null`() {
        assertNull(locate("""{"@type":"House","name":"Nice house"}"""))
    }
}
