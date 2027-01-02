package er.codes.saltyvote.scrape.scrapers

import er.codes.saltyvote.scrape.model.ScrapeDataEvent
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.io.File
import java.time.Instant

/** Reads a holiday home from www.novasol.com, so that titles are English whatever country the link is from */
@Component
class NovasolScraper(
    private val pictureDownloader: PictureDownloader,
    private val pageClient: ListingPageClient,
) : ScraperStrategy {
    private val log = KotlinLogging.logger { }

    override val site = NovasolUrl.SITE

    override fun canHandle(url: String): Boolean = NovasolUrl.matches(url)

    override fun scrape(event: ScrapeDataEvent): ScrapedData? {
        val listingUrl = NovasolUrl.toListingUrl(event.targetUrl)
        if (listingUrl == null) {
            log.warn { "Not a Novasol holiday home link: ${event.targetUrl}" }
            return null
        }

        return try {
            val page = pageClient.fetch(listingUrl)
            page.block(Instant.now(), NovasolUrl)?.let { throw WebsiteBlockedException(it.detail, it.retryAfter) }

            // Another website's page does not describe this house
            val data = if (NovasolUrl.matches(page.url)) NovasolListingParser.parse(page.document) else null
            if (data == null) {
                // Tells a missing house (404) and a changed page layout (200) apart
                log.warn { "No listing data at ${page.url}: status ${page.status}" }
            }
            data
        } catch (e: WebsiteBlockedException) {
            throw e
        } catch (e: Exception) {
            log.error(e) { "Error scraping Novasol house $listingUrl" }
            null
        }
    }

    override fun retryPictureDownload(
        voteOptionId: Long,
        pictureUrl: String,
    ): File? = pictureDownloader.download(voteOptionId, pictureUrl, PICTURE_HEADERS)

    private companion object {
        // Without these the pictures have answered with 403
        val PICTURE_HEADERS =
            mapOf(
                "User-Agent" to
                    "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7)" +
                    " AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36",
                "Referer" to "https://www.novasol.at/",
                "Accept" to "image/avif,image/webp,image/apng,image/svg+xml,image/*,*/*;q=0.8",
            )
    }
}
