package er.codes.saltyvote.scrape.model

import java.time.Instant

enum class FailureType {
    /** Full scraping failed - need to re-scrape all data */
    FULL_SCRAPE_FAILED,

    /** Only picture download failed - data exists but picture is missing */
    PICTURE_DOWNLOAD_FAILED,
}

/**
 * @property failureCount how often scraping failed so far, 0 if no attempt is known, e.g. after a restart
 * @property nextAttempt the scheduled retry leaves the entry alone until then
 */
data class FailedScrapeEvent(
    val scrapeDataEvent: ScrapeDataEvent,
    val failureCount: Int = 0,
    val nextAttempt: Instant,
    val lastError: String? = null,
    val failureType: FailureType = FailureType.FULL_SCRAPE_FAILED,
)
