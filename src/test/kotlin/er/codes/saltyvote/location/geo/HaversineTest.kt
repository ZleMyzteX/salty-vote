package er.codes.saltyvote.location.geo

import kotlin.test.Test
import kotlin.test.assertEquals

class HaversineTest {
    private val vienna = GeoPoint(48.2082, 16.3738)

    @Test
    fun `vienna to medveja is about 365 km`() {
        assertEquals(365.0, Haversine.distanceKm(vienna, GeoPoint(45.27, 14.27)), 10.0)
    }

    @Test
    fun `same point is zero`() {
        assertEquals(0.0, Haversine.distanceKm(vienna, vienna), 1e-9)
    }

    @Test
    fun `takes the short way across the antimeridian`() {
        // One degree of longitude at the equator is ~111.2 km
        assertEquals(222.4, Haversine.distanceKm(GeoPoint(0.0, 179.0), GeoPoint(0.0, -179.0)), 1.0)
    }
}
