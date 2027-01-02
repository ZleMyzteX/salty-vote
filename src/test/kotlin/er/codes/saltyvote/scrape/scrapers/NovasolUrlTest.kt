package er.codes.saltyvote.scrape.scrapers

import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NovasolUrlTest {
    private val house = "https://www.novasol.com/holidayhome/cli137"

    @ParameterizedTest
    @ValueSource(
        strings = [
            "novasol.com", "www.novasol.co.uk", "www.novasol.us", "www.novasol.dk", "www.novasol.de",
            "www.novasol.at", "www.novasol.hr", "www.novasol.it", "www.novasol.no", "www.novasol.nl",
            "www.novasol.pl", "www.novasol.se", "www.novasol-vacances.fr", "www.novasol-vacaciones.es",
            "WWW.NOVASOL.AT",
        ],
    )
    fun `every country site leads to the same house`(host: String) {
        val link = "https://$host/holidayhome/labin-cli137?adult=2#photos"

        assertTrue(NovasolUrl.matches(link))
        assertEquals(house, NovasolUrl.toListingUrl(link))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "https://www.novasol.com/p/CLI137",
            "https://www.novasol.com/holidayhome/croatia/istria/rabac/holiday-home-labin-cli137/",
            "https://www.novasol.com/holidayhome/wrong-slug-cli137",
            "https://www.novasol.com/holidayhome/cli137",
        ],
    )
    fun `only the code at the end of the path counts`(link: String) {
        assertEquals("CLI137", NovasolUrl.propertyCode(link))
    }

    @ParameterizedTest
    @CsvSource("a1053, A1053", "b40034, B40034", "i58056, I58056", "p52476, P52476")
    fun `codes have up to three letters and six digits`(
        slug: String,
        code: String,
    ) {
        assertEquals(code, NovasolUrl.propertyCode("https://www.novasol.de/ferienhaus/$slug"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "https://www.novasol.com/",
            "https://www.novasol.com/holidayhome/croatia",
            "https://www.novasol.com/search?code=cli137",
            "https://www.novasol.com/holidayhome/abcd1234",
        ],
    )
    fun `other pages lead to no house`(link: String) {
        assertTrue(NovasolUrl.matches(link))
        assertNull(NovasolUrl.toListingUrl(link))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "https://novasol.evil.com/holidayhome/cli137",
            "https://www.novasol.com.evil.com/holidayhome/cli137",
            "https://evilnovasol.com/holidayhome/cli137",
            "https://www.airbnb.com/rooms/1",
            "ftp://www.novasol.com/holidayhome/cli137",
            "",
        ],
    )
    fun `other hosts are not Novasol`(link: String) {
        assertFalse(NovasolUrl.matches(link))
        assertNull(NovasolUrl.toListingUrl(link))
        assertNull(NovasolUrl.stayDates("$link?start=03-07-2027&nights=7"))
    }

    @Test
    fun `dates are the arrival and a number of nights`() {
        assertEquals(
            StayDates(LocalDate.parse("2027-07-03"), LocalDate.parse("2027-07-10")),
            NovasolUrl.stayDates("$house?start=03-07-2027&nights=7"),
        )
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "start=2027-07-03&nights=7",
            "date=03-07-2027&nights=7",
            "start=31-02-2027&nights=7",
            "start=3-7-2027&nights=7",
            "start=03-07-2027",
            "nights=7",
            "start=03-07-2027&nights=0",
            "start=03-07-2027&nights=-1",
            "start=03-07-2027&nights=week",
        ],
    )
    fun `everything else is no dates`(query: String) {
        assertNull(NovasolUrl.stayDates("$house?$query"))
    }

    @Test
    fun `guests are read with both spellings`() {
        val guests = StayGuests(adults = 4, children = 2, infants = 1, pets = 1)

        assertEquals(guests, NovasolUrl.guests("$house?adult=4&child=2&infant=1&pets=1"))
        assertEquals(guests, NovasolUrl.guests("$house?adults=4&children=2&infant=1&pets=1"))
    }

    @Test
    fun `without adults there are two`() {
        assertEquals(StayGuests(adults = 2), NovasolUrl.guests(house))
        assertEquals(StayGuests(adults = 2, children = 1), NovasolUrl.guests("$house?adult=0&child=1"))
    }

    @Test
    fun `the same house on two sites is the same listing`() {
        assertTrue(
            ListingSites.isSameListing(
                "https://www.novasol.at/ferienhaus/labin-cli137?start=03-07-2027&nights=7",
                "https://www.novasol.dk/p/CLI137",
            ),
        )
        assertFalse(ListingSites.isSameListing("$house", "https://www.novasol.com/p/CLI138"))
    }
}
