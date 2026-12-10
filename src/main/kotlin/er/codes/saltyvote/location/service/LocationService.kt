package er.codes.saltyvote.location.service

import er.codes.saltyvote.jooq.enums.LocationSource
import er.codes.saltyvote.jooq.tables.daos.VoteOptionLocationDao
import er.codes.saltyvote.jooq.tables.daos.VoteOptionsDao
import er.codes.saltyvote.jooq.tables.daos.VotesDao
import er.codes.saltyvote.jooq.tables.pojos.VoteOptionLocation
import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.jooq.tables.pojos.Votes
import er.codes.saltyvote.jooq.tables.references.VOTES
import er.codes.saltyvote.jooq.tables.references.VOTE_OPTIONS
import er.codes.saltyvote.jooq.tables.references.VOTE_OPTION_LOCATION
import er.codes.saltyvote.location.TravelProperties
import er.codes.saltyvote.location.geo.CountryCode
import er.codes.saltyvote.location.geo.GeoPoint
import er.codes.saltyvote.location.geo.Haversine
import er.codes.saltyvote.location.geocoding.Geocoder
import er.codes.saltyvote.location.geocoding.GeocodingUnavailableException
import er.codes.saltyvote.location.model.LocationChangedEvent
import er.codes.saltyvote.location.model.MapOptionDto
import er.codes.saltyvote.location.model.OptionLocationDto
import er.codes.saltyvote.location.model.ScrapedLocation
import er.codes.saltyvote.location.model.SetLocationDto
import er.codes.saltyvote.vote.service.VoteCollaboratorService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jooq.DSLContext
import org.springframework.context.ApplicationEventPublisher
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Locations of vote options. Owns the precedence rule: a location set by a user (searched or pinned) is never
 * replaced by one from the listing page; a user always replaces whatever is there.
 */
@Service
class LocationService(
    private val dsl: DSLContext,
    private val locationDao: VoteOptionLocationDao,
    private val votesDao: VotesDao,
    private val voteOptionsDao: VoteOptionsDao,
    private val voteCollaboratorService: VoteCollaboratorService,
    private val geocoder: Geocoder,
    private val properties: TravelProperties,
    private val eventPublisher: ApplicationEventPublisher,
) {
    private val log = KotlinLogging.logger { }

    fun getLocation(
        voteId: Long,
        optionId: Long,
    ): OptionLocationDto {
        getOptionOrThrow(voteId, optionId)
        return locationDao.fetchOneByVoteOptionId(optionId)?.let(::toDto)
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Option has no location")
    }

    fun setLocation(
        voteId: Long,
        optionId: Long,
        request: SetLocationDto,
        userId: UUID,
    ): OptionLocationDto {
        requireEditRights(voteId, optionId, userId)
        val location = validated(request)

        val written =
            write(
                VoteOptionLocation(
                    voteOptionId = optionId,
                    latitude = location.latitude,
                    longitude = location.longitude,
                    city = location.city,
                    countryCode = location.countryCode,
                    displayName = location.displayName,
                    source = location.source,
                    approximate = false,
                    updatedBy = userId,
                ),
                onlyOverScraped = false,
            )!!
        eventPublisher.publishEvent(LocationChangedEvent(optionId))
        return toDto(written)
    }

    fun deleteLocation(
        voteId: Long,
        optionId: Long,
        userId: UUID,
    ) {
        requireEditRights(voteId, optionId, userId)
        locationDao.deleteById(optionId)
    }

    /**
     * Stores the location found on the listing page, unless a user has set one.
     * With only a city, its centre is looked up; with nothing, the option stays without location.
     */
    fun upsertScraped(
        optionId: Long,
        scraped: ScrapedLocation,
    ) {
        val existing = locationDao.fetchOneByVoteOptionId(optionId)
        if (existing != null && existing.source != LocationSource.SCRAPED) return
        if (existing != null && isSameCity(existing, scraped)) return

        val location = resolve(optionId, scraped) ?: return
        if (existing != null && sameLocation(existing, location)) return

        if (write(location, onlyOverScraped = true) != null) {
            eventPublisher.publishEvent(LocationChangedEvent(optionId))
        }
    }

    /**
     * The listing link changed: a location taken from the old listing is wrong now. User locations stay.
     */
    fun clearScraped(optionId: Long) {
        dsl
            .deleteFrom(VOTE_OPTION_LOCATION)
            .where(VOTE_OPTION_LOCATION.VOTE_OPTION_ID.eq(optionId))
            .and(VOTE_OPTION_LOCATION.SOURCE.eq(LocationSource.SCRAPED))
            .execute()
    }

    fun hasLocation(optionId: Long): Boolean = locationDao.existsById(optionId)

    fun getLocationsForOptions(optionIds: Collection<Long>): Map<Long, OptionLocationDto> {
        if (optionIds.isEmpty()) return emptyMap()
        return locationDao.fetchByVoteOptionId(*optionIds.toLongArray()).associate { it.voteOptionId!! to toDto(it) }
    }

    /**
     * Every located option of every vote; like the vote list, visible to all authenticated users.
     */
    fun getMapOptions(): List<MapOptionDto> =
        dsl
            .select(
                VOTES.ID,
                VOTES.TITLE,
                VOTES.DONE,
                VOTE_OPTIONS.ID,
                VOTE_OPTIONS.LABEL,
                VOTE_OPTION_LOCATION.asterisk(),
            ).from(VOTE_OPTION_LOCATION)
            .join(VOTE_OPTIONS)
            .on(VOTE_OPTIONS.ID.eq(VOTE_OPTION_LOCATION.VOTE_OPTION_ID))
            .join(VOTES)
            .on(VOTES.ID.eq(VOTE_OPTIONS.VOTE_ID))
            .orderBy(VOTES.ID, VOTE_OPTIONS.ID)
            .fetch { record ->
                MapOptionDto(
                    voteId = record[VOTES.ID]!!,
                    voteTitle = record[VOTES.TITLE]!!,
                    optionId = record[VOTE_OPTIONS.ID]!!,
                    label = record[VOTE_OPTIONS.LABEL]!!,
                    done = record[VOTES.DONE] == true,
                    location = toDto(record.into(VOTE_OPTION_LOCATION).into(VoteOptionLocation::class.java)),
                )
            }

    fun toDto(location: VoteOptionLocation): OptionLocationDto {
        val origin = properties.origin.point()
        val point = GeoPoint(location.latitude!!, location.longitude!!)
        // A route to a previous origin is not shown; the scheduler recomputes it
        val routeIsCurrent =
            location.originLatitude != null &&
                abs(location.originLatitude!! - origin.latitude) < ORIGIN_TOLERANCE &&
                abs(location.originLongitude!! - origin.longitude) < ORIGIN_TOLERANCE

        return OptionLocationDto(
            latitude = point.latitude,
            longitude = point.longitude,
            city = location.city,
            countryCode = location.countryCode,
            displayName = location.displayName,
            source = location.source!!,
            approximate = location.approximate == true,
            straightLineKm = (Haversine.distanceKm(origin, point) * 10).roundToInt() / 10.0,
            routeDistanceKm =
                location.routeDistanceM
                    ?.takeIf {
                        routeIsCurrent
                    }?.let { (it / 100.0).roundToInt() / 10.0 },
            routeDurationMinutes =
                location.routeDurationS?.takeIf { routeIsCurrent }?.let {
                    (it / 60.0)
                        .roundToInt()
                },
            routeStatus = location.routeStatus?.takeIf { routeIsCurrent },
        )
    }

    private fun resolve(
        optionId: Long,
        scraped: ScrapedLocation,
    ): VoteOptionLocation? {
        if (scraped.latitude != null && scraped.longitude != null &&
            GeoPoint.isValid(scraped.latitude, scraped.longitude)
        ) {
            return VoteOptionLocation(
                voteOptionId = optionId,
                latitude = scraped.latitude,
                longitude = scraped.longitude,
                city = scraped.city,
                countryCode = scraped.countryCode,
                displayName = scraped.city,
                source = LocationSource.SCRAPED,
                approximate = scraped.approximate,
            )
        }

        val city = scraped.city ?: return null
        val match =
            try {
                geocoder.search(city, scraped.countryCode).firstOrNull()
            } catch (e: GeocodingUnavailableException) {
                // The next scrape tries again; until then the option can be located by hand
                log.warn { "Could not geocode '$city' for option $optionId: ${e.message}" }
                null
            } ?: return null

        // The listing named the place, the coordinates are only its centre
        return VoteOptionLocation(
            voteOptionId = optionId,
            latitude = match.latitude,
            longitude = match.longitude,
            city = match.city ?: city,
            countryCode = scraped.countryCode ?: match.countryCode,
            displayName = match.displayName,
            source = LocationSource.SCRAPED,
            approximate = true,
        )
    }

    /**
     * Inserts or replaces the location and drops the cached route of the previous one.
     * The precedence check is part of the statement, so a scrape that finished late cannot overwrite a user's pin.
     * @return the written row, null if a user's location was kept
     */
    private fun write(
        location: VoteOptionLocation,
        onlyOverScraped: Boolean,
    ): VoteOptionLocation? {
        location.updatedAt = OffsetDateTime.now()
        val record = dsl.newRecord(VOTE_OPTION_LOCATION, location)
        val upsert =
            dsl
                .insertInto(VOTE_OPTION_LOCATION)
                .set(record)
                .onConflict(VOTE_OPTION_LOCATION.VOTE_OPTION_ID)
                .doUpdate()
                .set(record)
        val guarded =
            if (onlyOverScraped) {
                upsert.where(
                    VOTE_OPTION_LOCATION.SOURCE.eq(LocationSource.SCRAPED),
                )
            } else {
                upsert
            }
        return guarded.returning().fetchOne()?.into(VoteOptionLocation::class.java)
    }

    /**
     * The stored location is the centre of the same city the listing names: geocoding it again would give the
     * same point, at the cost of a throttled request after every restart (the geocoder cache is in memory).
     */
    private fun isSameCity(
        existing: VoteOptionLocation,
        scraped: ScrapedLocation,
    ) = scraped.latitude == null &&
        existing.approximate == true &&
        scraped.city != null &&
        existing.city == scraped.city &&
        (scraped.countryCode == null || existing.countryCode == scraped.countryCode)

    private fun sameLocation(
        existing: VoteOptionLocation,
        new: VoteOptionLocation,
    ) = existing.latitude == new.latitude &&
        existing.longitude == new.longitude &&
        existing.city == new.city &&
        existing.countryCode == new.countryCode &&
        existing.approximate == new.approximate

    private fun validated(request: SetLocationDto): SetLocationDto {
        if (!GeoPoint.isValid(request.latitude, request.longitude)) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Coordinates out of range")
        }
        if (request.source == LocationSource.SCRAPED) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Source must be GEOCODED or MANUAL_PIN")
        }
        val countryCode =
            request.countryCode?.ifBlank { null }?.let {
                CountryCode.normalize(it)
                    ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Country code must be ISO 3166-1 alpha-2")
            }
        return request.copy(
            city =
                request.city
                    ?.trim()
                    ?.ifBlank { null }
                    ?.take(MAX_TEXT_LENGTH),
            countryCode = countryCode,
            displayName =
                request.displayName
                    ?.trim()
                    ?.ifBlank { null }
                    ?.take(MAX_TEXT_LENGTH),
        )
    }

    private fun requireEditRights(
        voteId: Long,
        optionId: Long,
        userId: UUID,
    ) {
        val (vote, option) = getOptionOrThrow(voteId, optionId)
        if (!voteCollaboratorService.canEditOption(vote, option, userId)) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "You are not allowed to change this option's location")
        }
    }

    private fun getOptionOrThrow(
        voteId: Long,
        optionId: Long,
    ): Pair<Votes, VoteOptions> {
        val vote =
            votesDao.fetchOneById(voteId) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Vote not found")
        val option =
            voteOptionsDao.fetchOneById(optionId)
                ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Option not found")
        if (option.voteId != voteId) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Option does not belong to this vote")
        }
        return vote to option
    }

    private companion object {
        const val MAX_TEXT_LENGTH = 300
        const val ORIGIN_TOLERANCE = 1e-6
    }
}
