package er.codes.saltyvote.scrape.service

import com.fasterxml.jackson.databind.ObjectMapper
import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.jooq.tables.references.VOTE_OPTIONS
import er.codes.saltyvote.jooq.tables.references.VOTE_OPTION_EXTERNAL_DATA
import er.codes.saltyvote.jooq.tables.references.VOTE_OPTION_LOCATION
import er.codes.saltyvote.location.model.ScrapedLocation
import er.codes.saltyvote.location.service.LocationService
import er.codes.saltyvote.scrape.model.ScrapeDataEvent
import er.codes.saltyvote.vote.model.getAirbnbLink
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.stereotype.Service
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Finds a location for options whose listing was scraped but that still have none, e.g. because the geocoder was
 * down, the page carried no location, or the scrape predates the location feature.
 *
 * The stored scrape is tried first, which costs only a geocoder request. Only when that gives nothing is the listing
 * scraped again. Options that stay without a location are tried less and less often, so a listing that never names
 * a place does not hit the website every few minutes. The backoff is kept in memory and starts over after a restart.
 */
@Service
class LocationRetryService(
    private val dsl: DSLContext,
    private val objectMapper: ObjectMapper,
    private val scrapeService: ScrapeService,
    private val scrapeRetryService: ScrapeRetryService,
    private val locationService: LocationService,
) {
    private val log = KotlinLogging.logger { }

    private val misses = ConcurrentHashMap<Long, Miss>()

    private data class Miss(
        val count: Int,
        val nextAttempt: Instant,
    )

    private data class Candidate(
        val optionId: Long,
        val link: String,
        val sourceUrl: String?,
        val rawPayload: JSONB?,
    )

    /**
     * @return the number of options tried
     */
    fun retryMissingLocations(
        limit: Int,
        now: Instant = Instant.now(),
    ): Int {
        val candidates = findCandidates()
        // Options that got a location or were deleted need no backoff any more
        misses.keys.retainAll(candidates.map { it.optionId }.toSet())

        val due =
            candidates
                .filter { (misses[it.optionId]?.nextAttempt ?: Instant.MIN) <= now }
                // A full scrape is pending there anyway, and it stores the location too
                .filterNot { scrapeRetryService.isQueued(it.optionId) }
                .take(limit)

        due.forEach { candidate ->
            runCatching { retry(candidate) }
                .onFailure { log.error(it) { "Location retry failed for option ${candidate.optionId}" } }
            if (!locationService.hasLocation(candidate.optionId)) recordMiss(candidate.optionId, now)
        }
        return due.size
    }

    /** When the option is tried next, null if it is due now */
    internal fun nextAttemptOf(optionId: Long): Instant? = misses[optionId]?.nextAttempt

    private fun retry(candidate: Candidate) {
        // A stored scrape of a previous link does not describe the current listing
        val stored = candidate.takeIf { it.sourceUrl == it.link }?.let { storedLocation(it.rawPayload) }
        if (stored != null) {
            log.info { "Retrying the location of option ${candidate.optionId} from the stored scrape" }
            locationService.upsertScraped(candidate.optionId, stored)
            if (locationService.hasLocation(candidate.optionId)) return
        }

        log.info { "Scraping option ${candidate.optionId} again for its location" }
        val result = scrapeService.scrape(ScrapeDataEvent(candidate.link, candidate.optionId))
        if (!result.success) log.info { "Rescrape of option ${candidate.optionId}: ${result.error}" }
    }

    private fun recordMiss(
        optionId: Long,
        now: Instant,
    ) {
        val miss =
            misses.compute(optionId) { _, previous ->
                val count = (previous?.count ?: 0) + 1
                Miss(count, now.plus(backoff(count)))
            }!!
        log.info {
            "Option $optionId still has no location after ${miss.count} attempt(s), next at ${miss.nextAttempt}"
        }
    }

    private fun storedLocation(rawPayload: JSONB?): ScrapedLocation? =
        runCatching {
            val node = rawPayload?.data()?.let(objectMapper::readTree)?.get("location")
            node?.takeUnless { it.isNull }?.let { objectMapper.treeToValue(it, ScrapedLocation::class.java) }
        }.getOrNull()

    private fun findCandidates(): List<Candidate> =
        dsl
            .select(
                VOTE_OPTIONS.asterisk(),
                VOTE_OPTION_EXTERNAL_DATA.SOURCE_URL,
                VOTE_OPTION_EXTERNAL_DATA.RAW_PAYLOAD,
            ).from(VOTE_OPTIONS)
            .join(VOTE_OPTION_EXTERNAL_DATA)
            .on(VOTE_OPTION_EXTERNAL_DATA.VOTE_OPTION_ID.eq(VOTE_OPTIONS.ID))
            .leftJoin(VOTE_OPTION_LOCATION)
            .on(VOTE_OPTION_LOCATION.VOTE_OPTION_ID.eq(VOTE_OPTIONS.ID))
            .where(VOTE_OPTION_LOCATION.VOTE_OPTION_ID.isNull)
            .orderBy(VOTE_OPTIONS.ID, VOTE_OPTION_EXTERNAL_DATA.ID.desc())
            .fetch()
            .mapNotNull { record ->
                val option = record.into(VOTE_OPTIONS).into(VoteOptions::class.java)
                val link = option.getAirbnbLink()?.ifBlank { null } ?: return@mapNotNull null
                Candidate(
                    optionId = option.id!!,
                    link = link,
                    sourceUrl = record[VOTE_OPTION_EXTERNAL_DATA.SOURCE_URL],
                    rawPayload = record[VOTE_OPTION_EXTERNAL_DATA.RAW_PAYLOAD],
                )
            }
            // During a replace an option briefly has two rows; the newest comes first
            .distinctBy { it.optionId }

    companion object {
        private val FIRST_BACKOFF: Duration = Duration.ofHours(1)
        private val MAX_BACKOFF: Duration = Duration.ofHours(24)

        /** 1h, 2h, 4h, ... up to a day */
        fun backoff(misses: Int): Duration {
            val factor = 1L shl (misses - 1).coerceIn(0, 10)
            return FIRST_BACKOFF.multipliedBy(factor).coerceAtMost(MAX_BACKOFF)
        }
    }
}
