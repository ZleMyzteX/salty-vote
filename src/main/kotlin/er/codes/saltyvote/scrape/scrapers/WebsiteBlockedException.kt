package er.codes.saltyvote.scrape.scrapers

import java.time.Duration

/**
 * The website refused the request itself, which says nothing about the listing.
 *
 * @property retryAfter how long the website wants to be left alone, null if it does not say
 */
class WebsiteBlockedException(
    val detail: String,
    val retryAfter: Duration?,
) : RuntimeException("The website refused the request: $detail")
