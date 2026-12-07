package er.codes.saltyvote.scrape.scrapers

import er.codes.saltyvote.scrape.ScrapeStorageProperties
import er.codes.saltyvote.scrape.model.ScrapeDataEvent
import io.github.oshai.kotlinlogging.KotlinLogging
import org.jsoup.Jsoup
import org.springframework.stereotype.Component
import java.io.File
import java.net.URL

@Component
class AirbnbScraper(
    private val storageProperties: ScrapeStorageProperties,
) : ScraperStrategy {
    private val log = KotlinLogging.logger { }

    override fun canHandle(url: String): Boolean = AirbnbUrl.isAirbnb(url)

    override fun scrape(event: ScrapeDataEvent): ScrapedData? {
        val listingUrl = AirbnbUrl.toListingUrl(event.targetUrl)
        if (listingUrl == null) {
            log.warn { "Not an Airbnb listing link: ${event.targetUrl}" }
            return null
        }

        return try {
            val response =
                Jsoup
                    .connect(listingUrl)
                    .userAgent(USER_AGENT)
                    .header("Accept-Language", "en")
                    .timeout(TIMEOUT_MS)
                    .ignoreHttpErrors(true)
                    .execute()
            val document = response.parse()

            AirbnbListingParser.parse(document).also {
                if (it == null) {
                    // Tells a removed listing (410), a bot block (403/429) and a changed page layout (200) apart
                    log.warn {
                        "No listing data at ${response.url()}: status ${response.statusCode()}, title '${document.title()}'"
                    }
                }
            }
        } catch (e: Exception) {
            log.error(e) { "Error scraping Airbnb listing $listingUrl" }
            null
        }
    }

    override fun retryPictureDownload(
        voteOptionId: Long,
        pictureUrl: String,
    ): File? =
        try {
            // Ensure upload directory exists
            val downloadPath = storageProperties.getDownloadPath().toFile()
            if (!downloadPath.exists()) {
                downloadPath.mkdirs()
                log.info { "Created airbnbPic directory: ${downloadPath.absolutePath}" }
            }

            val fileName = "property_$voteOptionId.png"
            val file = File(downloadPath, fileName)

            log.info { "Downloading Airbnb image to: ${file.absolutePath}" }
            URL(pictureUrl).openStream().use { input ->
                file.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            log.info { "Airbnb image downloaded successfully!" }
            file
        } catch (e: Exception) {
            log.error(e) { "Error downloading Airbnb picture for vote option $voteOptionId" }
            null
        }

    private companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        const val TIMEOUT_MS = 15_000
    }
}
