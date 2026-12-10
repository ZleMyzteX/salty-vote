package er.codes.saltyvote.location.geo

import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Great-circle distance on a spherical earth. Off by up to 0.5 % against the ellipsoid, plenty for "how far away".
 */
object Haversine {
    private const val EARTH_RADIUS_KM = 6371.0088

    fun distanceKm(
        from: GeoPoint,
        to: GeoPoint,
    ): Double {
        val dLat = Math.toRadians(to.latitude - from.latitude)
        val dLon = Math.toRadians(to.longitude - from.longitude)
        val a =
            sin(dLat / 2).pow(2) +
                cos(Math.toRadians(from.latitude)) * cos(Math.toRadians(to.latitude)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_KM * asin(sqrt(a.coerceIn(0.0, 1.0)))
    }
}
