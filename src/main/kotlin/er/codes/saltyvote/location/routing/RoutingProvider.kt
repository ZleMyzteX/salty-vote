package er.codes.saltyvote.location.routing

import er.codes.saltyvote.location.geo.GeoPoint

/**
 * Computes a driving route. Implementations never throw: failures are a [RouteResult.Error], retried later.
 */
interface RoutingProvider {
    // Stored with the route, so a switch of provider is visible in the data
    val name: String

    fun route(
        from: GeoPoint,
        to: GeoPoint,
    ): RouteResult
}

sealed interface RouteResult {
    data class Found(
        val distanceMeters: Int,
        val durationSeconds: Int,
    ) : RouteResult

    // E.g. an island without ferry data, or a pin in the sea: retrying does not help
    data object NoRoute : RouteResult

    data class Error(
        val message: String,
    ) : RouteResult
}
