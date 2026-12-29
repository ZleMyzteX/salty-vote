package er.codes.saltyvote.scrape.scrapers

import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AirbnbUrlTest {
    @ParameterizedTest
    @ValueSource(
        strings = [
            "https://www.airbnb.co.uk/rooms/123?unique_share_id=10b974c7&s=76&check_in=2027-07-03&adults=10",
            "https://www.airbnb.com/rooms/123",
            "https://airbnb.de/rooms/123/",
            "https://www.airbnb.com.au/rooms/plus/123",
            "https://de.airbnb.com/rooms/123#photos",
            " https://WWW.AIRBNB.AT/rooms/123 ",
        ],
    )
    fun `room links of all domains lead to the same listing`(url: String) {
        assertEquals("https://www.airbnb.com/rooms/123", AirbnbUrl.toListingUrl(url))
    }

    @ParameterizedTest
    @ValueSource(strings = ["https://www.airbnb.co.uk/l/AbC123", "https://www.airbnb.com/h/my-house"])
    fun `share and custom links are kept without parameters`(url: String) {
        assertEquals(url, AirbnbUrl.toListingUrl("$url?s=76"))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "https://www.airbnb.com/",
            "https://www.airbnb.com/s/Croatia/homes",
            "https://www.airbnb.com/wishlists/123",
            "https://www.airbnb.com/rooms/abc",
        ],
    )
    fun `other airbnb pages are not listings`(url: String) {
        assertTrue(AirbnbUrl.isAirbnb(url))
        assertNull(AirbnbUrl.toListingUrl(url))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "https://www.novasol.com/rooms/123",
            "https://airbnb.evil.com/rooms/123",
            "https://notairbnb.com/rooms/123",
            "http://localhost/rooms/123?x=airbnb.com",
            "ftp://airbnb.com/rooms/123",
            "not a url",
        ],
    )
    fun `foreign links are not airbnb links`(url: String) {
        assertFalse(AirbnbUrl.isAirbnb(url))
        assertNull(AirbnbUrl.toListingUrl(url))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "https://www.airbnb.co.uk/rooms/123?s=76&check_in=2027-07-03&adults=10&check_out=2027-07-10",
            "https://airbnb.de/rooms/123/?check_out=2027-07-10&check_in=2027-07-03#photos",
            "https://www.airbnb.com/l/AbC123?check_in=2027%2D07%2D03&check_out=2027-07-10",
        ],
    )
    fun `reads the dates of a stay`(url: String) {
        assertEquals(StayDates(LocalDate.parse("2027-07-03"), LocalDate.parse("2027-07-10")), AirbnbUrl.stayDates(url))
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "https://www.airbnb.com/rooms/123",
            "https://www.airbnb.com/rooms/123?check_in=2027-07-03",
            "https://www.airbnb.com/rooms/123?check_out=2027-07-10",
            "https://www.airbnb.com/rooms/123?check_in=&check_out=2027-07-10",
            "https://www.airbnb.com/rooms/123?check_in&check_out",
            "https://www.airbnb.com/rooms/123?check_in=2027-07-10&check_out=2027-07-03",
            "https://www.airbnb.com/rooms/123?check_in=2027-07-03&check_out=2027-07-03",
            "https://www.airbnb.com/rooms/123?check_in=2027-02-30&check_out=2027-07-03",
            "https://www.airbnb.com/rooms/123?check_in=2027-07-03&check_out=%2B12027-07-03",
            "https://www.airbnb.com/rooms/123?xcheck_in=2027-07-03&check_out=2027-07-10",
            "https://airbnb.evil.com/rooms/123?check_in=2027-07-03&check_out=2027-07-10",
            "not a url",
        ],
    )
    fun `anything but a valid pair counts as no dates`(url: String) {
        assertNull(AirbnbUrl.stayDates(url))
    }

    @Test
    fun `only room links contain the listing id`() {
        assertEquals("123", AirbnbUrl.roomId("https://www.airbnb.de/rooms/plus/123?s=76"))
        assertNull(AirbnbUrl.roomId("https://www.airbnb.com/h/my-house"))
        assertNull(AirbnbUrl.roomId("https://airbnb.evil.com/rooms/123"))
    }
}
