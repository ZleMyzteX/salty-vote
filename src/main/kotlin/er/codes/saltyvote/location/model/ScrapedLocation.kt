package er.codes.saltyvote.location.model

/**
 * Location metadata of a listing page. Coordinates come as a pair or not at all.
 */
data class ScrapedLocation(
    val latitude: Double?,
    val longitude: Double?,
    val city: String?,
    val countryCode: String?,
    val approximate: Boolean,
)
