package er.codes.saltyvote.scrape.scrapers

import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class BookingUrlTest {
    private val hotel = "https://www.booking.com/hotel/at/sacher-wien.html"

    @Test
    fun `dates and other parameters do not belong to the listing`() {
        val link = "$hotel?checkin=2027-07-05&checkout=2027-07-10&group_adults=2&group_children=0&no_rooms=1#map"

        assertTrue(BookingUrl.matches(link))
        assertEquals(hotel, BookingUrl.toListingUrl(link))
        assertTrue(ListingSites.isSameListing(link, "$hotel?checkin=2027-08-07&checkout=2027-08-14"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "https://www.booking.com/Share-AbC123",
            "https://booking.com/searchresults.html?ss=Wien",
            "https://secure.booking.com/",
        ],
    )
    fun `other Booking links are recognised but lead to no known listing`(link: String) {
        assertTrue(BookingUrl.matches(link))
        assertNull(BookingUrl.toListingUrl(link))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "https://booking.evil.com/hotel/at/sacher-wien.html",
            "https://www.booking.com.evil.com/hotel/at/sacher-wien.html",
            "https://evilbooking.com/hotel/at/sacher-wien.html",
        ],
    )
    fun `other hosts are not Booking`(link: String) {
        assertFalse(BookingUrl.matches(link))
        assertNull(BookingUrl.toListingUrl(link))
    }
}
