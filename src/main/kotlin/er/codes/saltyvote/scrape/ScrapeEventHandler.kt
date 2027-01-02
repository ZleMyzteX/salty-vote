package er.codes.saltyvote.scrape

import er.codes.saltyvote.scrape.model.FailureType
import er.codes.saltyvote.scrape.model.ScrapeDataEvent
import er.codes.saltyvote.scrape.service.ScrapeRetryService
import er.codes.saltyvote.scrape.service.ScrapeService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.context.event.EventListener
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import java.util.concurrent.CompletableFuture

@Component
class ScrapeEventHandler(
    private val scrapeService: ScrapeService,
    private val retryService: ScrapeRetryService,
) {
    private val log = KotlinLogging.logger { }

    @Async("scrapeTaskExecutor")
    @EventListener
    fun handleScrapeEvent(event: ScrapeDataEvent): CompletableFuture<Void> {
        // Queued as a failure, it would be retried forever
        if (!scrapeService.canScrape(event.targetUrl)) {
            log.debug { "Nothing to fetch for vote option ${event.voteOptionId}: ${event.targetUrl}" }
            return CompletableFuture.completedFuture(null)
        }

        log.info {
            "Got a scrape event for vote option id ${event.voteOptionId}" +
                "\n Target Url: ${event.targetUrl}"
        }

        try {
            val result = scrapeService.scrape(event)

            if (result.postponedUntil != null) {
                retryService.postponeScrape(event, result.postponedUntil)
            } else if (result.success) {
                log.info { "Successfully scraped vote option ${event.voteOptionId}" }
                // Remove from retry queue if it was there from a previous failure
                retryService.removeSuccessfulScrape(event.voteOptionId)
            } else {
                // Determine failure type based on error message
                val failureType =
                    if (result.error?.contains("picture", ignoreCase = true) == true) {
                        FailureType.PICTURE_DOWNLOAD_FAILED
                    } else {
                        FailureType.FULL_SCRAPE_FAILED
                    }

                log.warn { "Scrape failed for vote option ${event.voteOptionId}: ${result.error} (type: $failureType)" }
                retryService.addFailedScrape(event, result.error, failureType)
            }
        } catch (e: Exception) {
            log.error(e) { "Exception while handling scrape event for vote option ${event.voteOptionId}" }
            retryService.addFailedScrape(event, e.message, FailureType.FULL_SCRAPE_FAILED)
        }

        return CompletableFuture.completedFuture(null)
    }
}
