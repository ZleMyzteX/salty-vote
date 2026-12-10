package er.codes.saltyvote.location.model

import er.codes.saltyvote.jooq.enums.LocationSource

/**
 * Where an option is and how far it is from the travel origin.
 * The route fields are null until computed, when no road route exists, or while the origin changed since.
 */
data class OptionLocationDto(
    val latitude: Double,
    val longitude: Double,
    val city: String?,
    val countryCode: String?,
    val displayName: String?,
    val source: LocationSource,
    val approximate: Boolean,
    val straightLineKm: Double,
    val routeDistanceKm: Double?,
    val routeDurationMinutes: Int?,
    // OK | NO_ROUTE | ERROR, null while pending
    val routeStatus: String?,
)

/**
 * A location chosen by a user: a geocoder result ([LocationSource.GEOCODED]) or a pin ([LocationSource.MANUAL_PIN]).
 */
data class SetLocationDto(
    val latitude: Double,
    val longitude: Double,
    val city: String? = null,
    val countryCode: String? = null,
    val displayName: String? = null,
    val source: LocationSource,
)

data class GeocodeResultDto(
    val displayName: String,
    val latitude: Double,
    val longitude: Double,
    val city: String?,
    val countryCode: String?,
)

data class TravelOriginDto(
    val name: String,
    val latitude: Double,
    val longitude: Double,
)

/**
 * One located option on the map of all votes.
 */
data class MapOptionDto(
    val voteId: Long,
    val voteTitle: String,
    val optionId: Long,
    val label: String,
    val done: Boolean,
    val location: OptionLocationDto,
)
