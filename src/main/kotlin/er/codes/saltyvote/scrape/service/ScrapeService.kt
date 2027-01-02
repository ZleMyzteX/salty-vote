package er.codes.saltyvote.scrape.service

import com.fasterxml.jackson.databind.ObjectMapper
import er.codes.saltyvote.availability.AvailabilityCheckService
import er.codes.saltyvote.availability.CheckResult
import er.codes.saltyvote.jooq.tables.daos.LocalPictureStoreDao
import er.codes.saltyvote.jooq.tables.daos.VoteOptionExternalDataDao
import er.codes.saltyvote.jooq.tables.pojos.LocalPictureStore
import er.codes.saltyvote.jooq.tables.pojos.VoteOptionExternalData
import er.codes.saltyvote.location.model.ScrapedLocation
import er.codes.saltyvote.location.service.LocationService
import er.codes.saltyvote.scrape.model.ScrapeDataEvent
import er.codes.saltyvote.scrape.model.ScrapeResult
import er.codes.saltyvote.scrape.scrapers.ScraperStrategy
import er.codes.saltyvote.scrape.scrapers.WebsiteBlockedException
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jooq.JSONB
import org.springframework.stereotype.Service
import java.io.File

@Service
class ScrapeService(
    private val objectMapper: ObjectMapper,
    private val voteOptionExternalDataDao: VoteOptionExternalDataDao,
    private val pictureStoreDao: LocalPictureStoreDao,
    private val scrapers: List<ScraperStrategy>,
    private val locationService: LocationService,
    private val availabilityCheckService: AvailabilityCheckService,
) {
    private val log = KotlinLogging.logger { }

    /** Whether details can be fetched from the link's website at all. Trying again does not help if not */
    fun canScrape(url: String): Boolean = scraperFor(url) != null

    private fun scraperFor(url: String): ScraperStrategy? = scrapers.firstOrNull { it.canHandle(url) }

    /**
     * Requests the listing's page, unless the website is paused after a block. Every scrape goes through here, whether
     * it was caused by saving, a retry or a manual refresh. Must not be called within a transaction.
     */
    fun scrape(target: ScrapeDataEvent): ScrapeResult {
        // Select the appropriate scraper based on URL
        val scraper = scraperFor(target.targetUrl)

        if (scraper == null) {
            log.warn { "No scraper found for target url ${target.targetUrl}" }
            return ScrapeResult.failure("No scraper available for this URL")
        }

        scraper.site?.let(availabilityCheckService::pausedUntil)?.let { until ->
            log.info { "Not scraping ${target.targetUrl} before $until, ${scraper.site} is paused" }
            return ScrapeResult.postponed(until)
        }

        log.info { "Using ${scraper.javaClass.simpleName} for ${target.targetUrl}" }

        val data =
            try {
                scraper.scrape(target)
            } catch (e: WebsiteBlockedException) {
                val site = scraper.site ?: return ScrapeResult.failure(e.message)
                // Counts for the availability check too: the website does not care which request it was
                val blocked = CheckResult.Blocked(e.detail, e.retryAfter)
                return ScrapeResult.postponed(availabilityCheckService.reportBlock(site, blocked))
            }

        if (data == null) {
            log.warn { "Scraper failed to extract data for target url ${target.targetUrl}" }
            return ScrapeResult.failure("Scraper could not extract data from page")
        }

        return try {
            // Try to download picture using scraper's method
            val picture = scraper.retryPictureDownload(target.voteOptionId, data.pictureUrl)
            val pictureLocalId =
                if (picture != null) {
                    val localPictureStore = LocalPictureStore(localPath = picture.absolutePath)
                    pictureStoreDao.insert(localPictureStore)
                    localPictureStore.id
                } else {
                    log.warn {
                        "Failed to download picture for vote option ${target.voteOptionId}, saving data without picture"
                    }
                    null
                }

            replaceExternalData(
                VoteOptionExternalData(
                    voteOptionId = target.voteOptionId,
                    sourceUrl = target.targetUrl,
                    airbnbTitle = data.name,
                    airbnbReviewCount = data.reviewCount.toBigDecimal(),
                    airbnbStarRating = data.starRating.toBigDecimal(),
                    airbnbPictureUrl = data.pictureUrl,
                    airbnbPictureLocalId = pictureLocalId,
                    rawPayload = JSONB.valueOf(objectMapper.writeValueAsString(data)),
                ),
            )

            log.info { "Successfully scraped and stored data for vote option ${target.voteOptionId}" }

            data.location?.let { storeLocation(target.voteOptionId, it) }

            // Return success but indicate if picture is missing
            if (pictureLocalId == null) {
                ScrapeResult.failure("Data saved but picture download failed")
            } else {
                ScrapeResult.success()
            }
        } catch (e: Exception) {
            log.error(e) { "Error storing scraped data for vote option ${target.voteOptionId}" }
            ScrapeResult.failure("Data storage failed: ${e.message}")
        }
    }

    // The scrape result stands even if the location cannot be stored; it can still be set by hand
    private fun storeLocation(
        voteOptionId: Long,
        location: ScrapedLocation,
    ) {
        runCatching {
            locationService.upsertScraped(voteOptionId, location)
        }.onFailure { log.error(it) { "Could not store the location of vote option $voteOptionId" } }
    }

    // Synchronized because a manual refresh can overlap with the retry scheduler
    @Synchronized
    private fun replaceExternalData(newData: VoteOptionExternalData) {
        val previous = voteOptionExternalDataDao.fetchByVoteOptionId(newData.voteOptionId!!)
        voteOptionExternalDataDao.insert(newData)
        voteOptionExternalDataDao.delete(previous)
    }

    /**
     * The picture files do not survive a redeploy, so the database reference alone is not enough
     */
    fun hasPictureFile(externalData: VoteOptionExternalData): Boolean =
        externalData.airbnbPictureLocalId
            ?.let { pictureStoreDao.fetchOneById(it)?.localPath }
            ?.let { File(it).isFile } ?: false

    fun retryPictureDownload(voteOptionId: Long): ScrapeResult {
        try {
            // Fetch existing external data
            val externalData = voteOptionExternalDataDao.fetchByVoteOptionId(voteOptionId).firstOrNull()

            if (externalData == null) {
                log.warn { "No external data found for vote option $voteOptionId" }
                return ScrapeResult.failure("No external data found for this vote option")
            }

            if (hasPictureFile(externalData)) {
                log.info {
                    "Vote option $voteOptionId already has a picture (ID: ${externalData.airbnbPictureLocalId})"
                }
                return ScrapeResult.success()
            }

            val pictureUrl = externalData.airbnbPictureUrl
            if (pictureUrl.isNullOrBlank()) {
                log.warn { "No picture URL available for vote option $voteOptionId" }
                return ScrapeResult.failure("No picture URL available")
            }

            // Find the appropriate scraper based on source URL
            val sourceUrl = externalData.sourceUrl ?: ""
            val scraper = scraperFor(sourceUrl)

            if (scraper == null) {
                log.warn { "No scraper found for source URL: $sourceUrl" }
                return ScrapeResult.failure("No scraper available for this URL")
            }

            log.info { "Using ${scraper.javaClass.simpleName} to retry picture download for vote option $voteOptionId" }

            // Try to download the picture using scraper's method
            val picture = scraper.retryPictureDownload(voteOptionId, pictureUrl)

            if (picture == null) {
                log.error { "Failed to download picture for vote option $voteOptionId" }
                return ScrapeResult.failure("Picture download failed")
            }

            // Store the picture
            val localPictureStore = LocalPictureStore(localPath = picture.absolutePath)
            pictureStoreDao.insert(localPictureStore)

            // Update the external data with the picture ID
            externalData.airbnbPictureLocalId = localPictureStore.id
            voteOptionExternalDataDao.update(externalData)

            log.info { "Successfully downloaded and stored picture for vote option $voteOptionId" }
            return ScrapeResult.success()
        } catch (e: Exception) {
            log.error(e) { "Error retrying picture download for vote option $voteOptionId" }
            return ScrapeResult.failure("Picture download retry failed: ${e.message}")
        }
    }
}
