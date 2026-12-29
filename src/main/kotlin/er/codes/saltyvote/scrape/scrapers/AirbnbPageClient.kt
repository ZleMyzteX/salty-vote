package er.codes.saltyvote.scrape.scrapers

import org.jsoup.Connection
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.springframework.stereotype.Component
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URI
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * Sends all requests for listing data to Airbnb, so that they share user agent, headers and timeout.
 *
 * @param testServer receives all requests instead of the host in their URL, so that tests never call Airbnb
 */
@Component
class AirbnbPageClient(
    private val testServer: URI? = null,
    private val timeout: Duration = Duration.ofSeconds(15),
) {
    /**
     * Follows redirects. HTTP error statuses are returned like any other answer.
     *
     * @throws IOException if there is no complete answer
     */
    fun fetch(
        url: String,
        headers: Map<String, String> = emptyMap(),
    ): AirbnbPage {
        val response =
            Jsoup
                .connect(requestUrl(url))
                .userAgent(USER_AGENT)
                .header("Accept-Language", "en")
                .headers(headers)
                .timeout(timeout.toMillis().toInt())
                .ignoreHttpErrors(true)
                // The calendar answers with JSON, and a block may do so too: its status must not get lost
                .ignoreContentType(true)
                .execute()
        val bodyError = readBody(response)
        // For errors the status is enough
        if (bodyError != null && response.statusCode() < 400) throw bodyError
        return AirbnbPage(response, publicUrl(response.url().toString()), bodyError)
    }

    /**
     * Jsoup's timeout does not end a read that waits for a stalled body, which would block the calling job for good.
     *
     * @return the reason if the body could not be read
     */
    private fun readBody(response: Connection.Response): IOException? {
        val reading = FutureTask { response.readFully() }
        Thread.ofVirtual().name("airbnb-body").start(reading)
        return try {
            reading.get(timeout.toMillis(), TimeUnit.MILLISECONDS)
            null
        } catch (e: TimeoutException) {
            SocketTimeoutException("Body not received within $timeout").apply { initCause(e) }
        } catch (e: ExecutionException) {
            e.cause as? IOException ?: IOException(e.cause)
        } finally {
            // Interrupts the read if it is still waiting
            reading.cancel(true)
        }
    }

    private fun requestUrl(url: String): String {
        if (testServer == null) return url
        val uri = URI(url)
        return "$testServer${uri.rawPath}${uri.rawQuery?.let { "?$it" }.orEmpty()}"
    }

    private fun publicUrl(url: String): String =
        if (testServer != null && url.startsWith("$testServer/")) {
            "https://www.airbnb.com${url.removePrefix(testServer.toString())}"
        } else {
            url
        }

    private companion object {
        const val USER_AGENT =
            "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }
}

/** @property retryAfter how long Airbnb wants to be left alone, null if it does not say */
data class AirbnbBlock(
    val detail: String,
    val retryAfter: Duration?,
)

/**
 * An answer of Airbnb.
 *
 * @property url the final URL after all redirects
 */
class AirbnbPage(
    private val response: Connection.Response,
    val url: String,
    private val bodyError: IOException? = null,
) {
    val status: Int get() = response.statusCode()

    /** Both throw an [IOException] if the body of an error answer did not arrive */
    val body: String get() = readable().body()
    val document: Document by lazy { readable().parse() }

    fun header(name: String): String? = response.header(name)

    /** Set if Airbnb refused the request and wants to be left alone, null for every other answer */
    fun block(now: Instant): AirbnbBlock? {
        // The status of another website says nothing about Airbnb
        if (status !in BLOCK_STATUSES || !AirbnbUrl.isAirbnb(url)) return null
        return AirbnbBlock("status $status", header("Retry-After")?.let { parseRetryAfter(it, now) })
    }

    /** The header contains either seconds or an HTTP date */
    private fun parseRetryAfter(
        value: String,
        now: Instant,
    ): Duration? {
        val pause =
            if (SECONDS.matches(value.trim())) {
                Duration.ofSeconds(value.trim().toLong())
            } else {
                runCatching { ZonedDateTime.parse(value.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }
                    .getOrNull()
                    ?.let { Duration.between(now, it) }
            }
        return pause?.takeIf { it.isPositive }
    }

    private fun readable(): Connection.Response = bodyError?.let { throw it } ?: response

    private companion object {
        val BLOCK_STATUSES = setOf(403, 429, 503)

        // Limited so that adding the pause to the current time cannot overflow
        val SECONDS = Regex("""\d{1,9}""")
    }
}
