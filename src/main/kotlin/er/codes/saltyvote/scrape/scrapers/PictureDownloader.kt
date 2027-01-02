package er.codes.saltyvote.scrape.scrapers

import er.codes.saltyvote.scrape.ScrapeStorageProperties
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.io.File
import java.net.URL

/** Stores the pictures of listings, which are downloaded so that they survive the listing */
@Component
class PictureDownloader(
    private val storageProperties: ScrapeStorageProperties,
) {
    private val log = KotlinLogging.logger { }

    /** @return the downloaded file, or null if the download failed */
    fun download(
        voteOptionId: Long,
        pictureUrl: String,
        headers: Map<String, String> = emptyMap(),
    ): File? =
        try {
            val downloadPath = storageProperties.getDownloadPath().toFile()
            if (!downloadPath.exists()) {
                downloadPath.mkdirs()
                log.info { "Created download directory: ${downloadPath.absolutePath}" }
            }

            val file = File(downloadPath, "property_$voteOptionId.png")

            log.info { "Downloading $pictureUrl to: ${file.absolutePath}" }
            val connection = URL(pictureUrl).openConnection()
            headers.forEach(connection::setRequestProperty)
            connection.getInputStream().use { input ->
                file.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            file
        } catch (e: Exception) {
            log.error(e) { "Error downloading the picture for vote option $voteOptionId" }
            null
        }
}
