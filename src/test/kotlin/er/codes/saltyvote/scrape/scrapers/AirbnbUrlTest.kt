package er.codes.saltyvote.scrape.scrapers

import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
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
}
