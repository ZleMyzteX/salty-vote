package er.codes.saltyvote.scrape.scrapers

import er.codes.saltyvote.scrape.model.ScrapeDataEvent
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.io.File
import java.time.Instant

@Component
class AirbnbScraper(
    private val pictureDownloader: PictureDownloader,
    private val pageClient: ListingPageClient,
) : ScraperStrategy {
    private val log = KotlinLogging.logger { }

    override val site = AirbnbUrl.SITE

    override fun canHandle(url: String): Boolean = AirbnbUrl.isAirbnb(url)

    override fun scrape(event: ScrapeDataEvent): ScrapedData? {
        val listingUrl = AirbnbUrl.toListingUrl(event.targetUrl)
        if (listingUrl == null) {
            log.warn { "Not an Airbnb listing link: ${event.targetUrl}" }
            return null
        }

        return try {
            val page = pageClient.fetch(listingUrl)
            page.block(Instant.now(), AirbnbUrl)?.let { throw WebsiteBlockedException(it.detail, it.retryAfter) }

            AirbnbListingParser.parse(page.document).also {
                if (it == null) {
                    // Tells a removed listing (410) and a changed page layout (200) apart
                    log.warn {
                        "No listing data at ${page.url}: status ${page.status}, title '${page.document.title()}'"
                    }
                }
            }
        } catch (e: WebsiteBlockedException) {
            throw e
        } catch (e: Exception) {
            log.error(e) { "Error scraping Airbnb listing $listingUrl" }
            null
        }
    }

    override fun retryPictureDownload(
        voteOptionId: Long,
        pictureUrl: String,
    ): File? = pictureDownloader.download(voteOptionId, pictureUrl)
}
