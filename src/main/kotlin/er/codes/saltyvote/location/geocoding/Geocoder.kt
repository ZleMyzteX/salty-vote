package er.codes.saltyvote.location.geocoding

/**
 * Turns a place name or address into coordinates.
 */
interface Geocoder {
    /**
     * Up to five matches, best first.
     * @param countryCode ISO 3166-1 alpha-2 code that restricts the search, if known
     * @throws GeocodingUnavailableException when the service cannot be reached or answers nonsense
     */
    fun search(
        query: String,
        countryCode: String? = null,
    ): List<GeocodeResult>
}

data class GeocodeResult(
    val displayName: String,
    val latitude: Double,
    val longitude: Double,
    val city: String?,
    // ISO 3166-1 alpha-2, uppercase
    val countryCode: String?,
)

class GeocodingUnavailableException(
    message: String,
    cause: Throwable? = null,
) : RuntimeException(message, cause)
