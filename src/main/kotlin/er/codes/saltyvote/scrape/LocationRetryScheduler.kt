package er.codes.saltyvote.scrape

import er.codes.saltyvote.scrape.service.LocationRetryService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit

/**
 * Retries the location of scraped options that have none. Small batches: the geocoder allows one request a second
 * and a rescrape hits the listing website.
 */
@Component
class LocationRetryScheduler(
    private val locationRetryService: LocationRetryService,
) {
    private val log = KotlinLogging.logger { }

    @Scheduled(initialDelay = 2, fixedDelay = 15, timeUnit = TimeUnit.MINUTES)
    fun retryMissingLocations() {
        val tried = locationRetryService.retryMissingLocations(BATCH_SIZE)
        if (tried > 0) log.info { "Retried the location of $tried option(s)" }
    }

    private companion object {
        const val BATCH_SIZE = 5
    }
}
