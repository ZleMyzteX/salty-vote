package er.codes.saltyvote.location.geo

/**
 * A WGS 84 coordinate in decimal degrees.
 */
data class GeoPoint(
    val latitude: Double,
    val longitude: Double,
) {
    companion object {
        fun isValid(
            latitude: Double,
            longitude: Double,
        ) = latitude in -90.0..90.0 && longitude in -180.0..180.0
    }
}
