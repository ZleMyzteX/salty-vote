package er.codes.saltyvote.scrape.model

import java.time.Instant

/**
 * @property postponedUntil set if nothing was requested, because the website has blocked us and must be left alone
 * until then. This is no failure of the listing.
 */
data class ScrapeResult(
    val success: Boolean,
    val error: String? = null,
    val postponedUntil: Instant? = null,
) {
    companion object {
        fun success() = ScrapeResult(success = true)

        fun failure(error: String?) = ScrapeResult(success = false, error = error)

        fun postponed(until: Instant) =
            ScrapeResult(
                success = false,
                error = "The website is not contacted before $until, because it refused a request",
                postponedUntil = until,
            )
    }
}
