package er.codes.saltyvote.location.service

import er.codes.saltyvote.jooq.tables.daos.VoteOptionLocationDao
import er.codes.saltyvote.jooq.tables.references.VOTE_OPTION_LOCATION
import er.codes.saltyvote.location.TravelProperties
import er.codes.saltyvote.location.geo.GeoPoint
import er.codes.saltyvote.location.routing.RouteResult
import er.codes.saltyvote.location.routing.RoutingProvider
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jooq.DSLContext
import org.springframework.stereotype.Service
import java.time.Duration
import java.time.OffsetDateTime

/**
 * Computes the driving route from the configured origin and caches it with the location.
 */
@Service
class RouteService(
    private val dsl: DSLContext,
    private val locationDao: VoteOptionLocationDao,
    private val routingProvider: RoutingProvider,
    private val properties: TravelProperties,
) {
    private val log = KotlinLogging.logger { }

    fun compute(optionId: Long) {
        val location = locationDao.fetchOneByVoteOptionId(optionId) ?: return
        val origin = properties.origin.point()
        val result = routingProvider.route(origin, GeoPoint(location.latitude!!, location.longitude!!))
        log.info { "Route for option $optionId: $result" }

        val found = result as? RouteResult.Found
        val status =
            when (result) {
                is RouteResult.Found -> STATUS_OK
                RouteResult.NoRoute -> STATUS_NO_ROUTE
                is RouteResult.Error -> STATUS_ERROR
            }

        dsl
            .update(VOTE_OPTION_LOCATION)
            .set(VOTE_OPTION_LOCATION.ORIGIN_LATITUDE, origin.latitude)
            .set(VOTE_OPTION_LOCATION.ORIGIN_LONGITUDE, origin.longitude)
            .set(VOTE_OPTION_LOCATION.ROUTE_DISTANCE_M, found?.distanceMeters)
            .set(VOTE_OPTION_LOCATION.ROUTE_DURATION_S, found?.durationSeconds)
            .set(VOTE_OPTION_LOCATION.ROUTE_PROVIDER, routingProvider.name)
            .set(VOTE_OPTION_LOCATION.ROUTE_STATUS, status)
            .set(VOTE_OPTION_LOCATION.ROUTED_AT, OffsetDateTime.now())
            .where(VOTE_OPTION_LOCATION.VOTE_OPTION_ID.eq(optionId))
            // The location may have moved while the request ran; that change brings its own computation
            .and(VOTE_OPTION_LOCATION.LATITUDE.eq(location.latitude))
            .and(VOTE_OPTION_LOCATION.LONGITUDE.eq(location.longitude))
            .execute()
    }

    /**
     * Options whose route is missing, failed more than [ERROR_RETRY_AFTER] ago, or starts at a previous origin.
     */
    fun optionsNeedingRoute(limit: Int): List<Long> {
        val origin = properties.origin.point()
        val t = VOTE_OPTION_LOCATION
        return dsl
            .select(t.VOTE_OPTION_ID)
            .from(t)
            .where(t.ROUTE_STATUS.isNull)
            .or(t.ROUTE_STATUS.eq(STATUS_ERROR).and(t.ROUTED_AT.lt(OffsetDateTime.now().minus(ERROR_RETRY_AFTER))))
            .or(t.ORIGIN_LATITUDE.isDistinctFrom(origin.latitude))
            .or(t.ORIGIN_LONGITUDE.isDistinctFrom(origin.longitude))
            .orderBy(t.UPDATED_AT)
            .limit(limit)
            .fetch(t.VOTE_OPTION_ID)
            .filterNotNull()
    }

    companion object {
        const val STATUS_OK = "OK"
        const val STATUS_NO_ROUTE = "NO_ROUTE"
        const val STATUS_ERROR = "ERROR"
        private val ERROR_RETRY_AFTER: Duration = Duration.ofHours(1)
    }
}
