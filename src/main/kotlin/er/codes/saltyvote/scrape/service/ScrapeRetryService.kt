package er.codes.saltyvote.scrape.service

import er.codes.saltyvote.jooq.tables.daos.VoteOptionExternalDataDao
import er.codes.saltyvote.jooq.tables.daos.VoteOptionsDao
import er.codes.saltyvote.scrape.model.FailedScrapeEvent
import er.codes.saltyvote.scrape.model.FailureType
import er.codes.saltyvote.scrape.model.ScrapeDataEvent
import er.codes.saltyvote.scrape.scrapers.ListingSites
import er.codes.saltyvote.vote.model.getAirbnbLink
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/**
 * Remembers options whose scrape failed and decides when each is tried again.
 *
 * Every failure doubles the wait, so a listing that can never be scraped does not hit the website every few minutes.
 * The backoff is kept in memory and starts over after a restart.
 */
@Service
class ScrapeRetryService(
    private val optionDao: VoteOptionsDao,
    private val dao: VoteOptionExternalDataDao,
    private val scrapeService: ScrapeService,
) {
    private val log = KotlinLogging.logger { }

    private val failedScrapes = ConcurrentHashMap<Long, FailedScrapeEvent>()

    /**
     * Add a failed scrape event to the retry queue, or push its next attempt further away if it failed before
     */
    fun addFailedScrape(
        event: ScrapeDataEvent,
        error: String?,
        failureType: FailureType = FailureType.FULL_SCRAPE_FAILED,
        now: Instant = Instant.now(),
    ) {
        val voteOptionId = event.voteOptionId

        failedScrapes.compute(voteOptionId) { _, existing ->
            // Failures of a previous listing say nothing about this one
            val previous =
                existing?.takeIf {
                    ListingSites.isSameListing(
                        it.scrapeDataEvent.targetUrl,
                        event.targetUrl,
                    )
                }
            val failureCount = (previous?.failureCount ?: 0) + 1
            val nextAttempt = now.plus(backoff(failureCount))
            log.warn {
                "Scrape of vote option $voteOptionId failed $failureCount time(s) (type: $failureType), next at $nextAttempt"
            }
            FailedScrapeEvent(
                scrapeDataEvent = event,
                failureCount = failureCount,
                nextAttempt = nextAttempt,
                lastError = error,
                failureType = failureType,
            )
        }

        log.info { "Failed scrapes queue size: ${failedScrapes.size}" }
    }

    /**
     * Queue a scrape that was not attempted because the website is paused. It is due when the pause ends and does not
     * count as a failure, so the backoff stays as it was.
     */
    fun postponeScrape(
        event: ScrapeDataEvent,
        until: Instant,
    ) {
        failedScrapes.compute(event.voteOptionId) { _, existing ->
            val previous =
                existing?.takeIf {
                    ListingSites.isSameListing(
                        it.scrapeDataEvent.targetUrl,
                        event.targetUrl,
                    )
                }
            FailedScrapeEvent(
                scrapeDataEvent = event,
                failureCount = previous?.failureCount ?: 0,
                nextAttempt = until,
                lastError = "Website is paused",
                failureType = FailureType.FULL_SCRAPE_FAILED,
            )
        }
        log.info { "Scrape of vote option ${event.voteOptionId} is postponed until $until" }
    }

    /**
     * Remove a successfully scraped event from the retry queue
     */
    fun removeSuccessfulScrape(voteOptionId: Long) {
        failedScrapes.remove(voteOptionId)?.let {
            log.info {
                "Removed vote option $voteOptionId from retry queue after successful scrape (had ${it.failureCount} previous failures)"
            }
        }
    }

    /**
     * Get the failed scrapes that are due for a retry. Also queues options without scraped data or picture that have
     * no recorded failure; these are due at once.
     *
     * @param ignoreBackoff return every queued scrape, due or not
     */
    fun getFailedScrapesForRetry(
        now: Instant = Instant.now(),
        ignoreBackoff: Boolean = false,
    ): List<FailedScrapeEvent> {
        // Get all vote options from the database
        val allOptions = optionDao.findAll()

        // Forget options that were deleted in the meantime
        failedScrapes.keys.retainAll(allOptions.mapNotNull { it.id }.toSet())

        // Process each option to check if it needs scraping
        allOptions.forEach { option ->
            val optionId = option.id ?: return@forEach

            // Extract airbnbLink using extension function
            val airbnbLink = option.getAirbnbLink() ?: return@forEach

            // No attempt could succeed. An entry of a previous link is obsolete too
            if (!scrapeService.canScrape(airbnbLink)) {
                failedScrapes.remove(optionId)
                return@forEach
            }

            // Skip if already in failed scrapes queue
            if (refreshQueuedLink(optionId, airbnbLink)) {
                return@forEach
            }

            // Check if external data exists for this option
            val externalData = dao.fetchByVoteOptionId(optionId).firstOrNull()

            if (externalData == null) {
                queueDiscovered(optionId, airbnbLink, "No external data found", FailureType.FULL_SCRAPE_FAILED, now)
            } else if (!scrapeService.hasPictureFile(externalData)) {
                queueDiscovered(
                    optionId,
                    airbnbLink,
                    "Picture not downloaded",
                    FailureType.PICTURE_DOWNLOAD_FAILED,
                    now,
                )
            }
        }

        return failedScrapes.values.filter { ignoreBackoff || it.nextAttempt <= now }
    }

    /**
     * A scrape that was running while the link was edited queues the old link again. The same listing keeps its
     * backoff; an entry for another listing is dropped, so that the option is judged by its stored data instead.
     *
     * @return whether the option is still queued
     */
    private fun refreshQueuedLink(
        optionId: Long,
        currentLink: String,
    ): Boolean =
        failedScrapes.computeIfPresent(optionId) { _, queued ->
            val event = queued.scrapeDataEvent
            when {
                event.targetUrl == currentLink -> queued
                ListingSites.isSameListing(event.targetUrl, currentLink) ->
                    queued.copy(scrapeDataEvent = event.copy(targetUrl = currentLink))
                else -> null
            }
        } != null

    private fun queueDiscovered(
        optionId: Long,
        link: String,
        reason: String,
        failureType: FailureType,
        now: Instant,
    ) {
        log.info { "$reason for vote option $optionId, adding to retry queue" }
        // A scrape may have failed since the lookup; its backoff wins
        failedScrapes.putIfAbsent(
            optionId,
            FailedScrapeEvent(
                scrapeDataEvent = ScrapeDataEvent(link, optionId),
                nextAttempt = now,
                lastError = reason,
                failureType = failureType,
            ),
        )
    }

    /** Whether a retry is pending, no matter if it is due yet */
    fun isQueued(voteOptionId: Long): Boolean = failedScrapes.containsKey(voteOptionId)

    /** When the option is tried next, null if it is not queued */
    internal fun nextAttemptOf(voteOptionId: Long): Instant? = failedScrapes[voteOptionId]?.nextAttempt

    /**
     * Get the current size of the failed scrapes queue
     */
    fun getQueueSize(): Int = failedScrapes.size

    /**
     * Get statistics about failed scrapes
     */
    fun getStatistics(): Map<String, Any> {
        val events = failedScrapes.values.toList()
        return mapOf(
            "totalFailed" to events.size,
            "maxRetries" to (events.maxOfOrNull { it.failureCount } ?: 0),
            "avgRetries" to (events.map { it.failureCount }.average().takeIf { !it.isNaN() } ?: 0.0),
        )
    }

    companion object {
        private val FIRST_BACKOFF: Duration = Duration.ofMinutes(5)
        private val MAX_BACKOFF: Duration = Duration.ofHours(24)

        /** 5 min, 10 min, 20 min, ... up to a day */
        fun backoff(failures: Int): Duration {
            val factor = 1L shl (failures - 1).coerceIn(0, 10)
            return FIRST_BACKOFF.multipliedBy(factor).coerceAtMost(MAX_BACKOFF)
        }
    }
}
