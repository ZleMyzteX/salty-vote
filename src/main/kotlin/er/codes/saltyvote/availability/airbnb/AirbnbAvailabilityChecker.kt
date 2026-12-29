package er.codes.saltyvote.availability.airbnb

import er.codes.saltyvote.availability.AvailabilityChecker
import er.codes.saltyvote.availability.AvailabilityStatus
import er.codes.saltyvote.availability.CheckResult
import er.codes.saltyvote.scrape.scrapers.AirbnbListingParser
import er.codes.saltyvote.scrape.scrapers.AirbnbPage
import er.codes.saltyvote.scrape.scrapers.AirbnbPageClient
import er.codes.saltyvote.scrape.scrapers.AirbnbUrl
import er.codes.saltyvote.scrape.scrapers.StayDates
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Checks Airbnb listings: links with dates against the calendar, others only for existence.
 * Sends one request per check, at most two, and never retries.
 */
@Component
class AirbnbAvailabilityChecker(
    private val pageClient: AirbnbPageClient,
    private val calendarClient: AirbnbCalendarClient,
    private val clock: Clock = Clock.systemUTC(),
) : AvailabilityChecker {
    private val log = KotlinLogging.logger { }

    override val site = "airbnb"

    // The site is supported, so users should know when there is no current answer
    override val showUnreachable = true

    override fun targetOf(
        link: String,
        today: LocalDate,
    ): String? {
        val listingUrl = AirbnbUrl.toListingUrl(link) ?: return null
        val dates = AirbnbUrl.stayDates(link) ?: return listingUrl
        if (dates.checkIn < today) return null
        return "$listingUrl?check_in=${dates.checkIn}&check_out=${dates.checkOut}"
    }

    override fun hasDates(target: String): Boolean = AirbnbUrl.stayDates(target) != null

    override fun check(target: String): CheckResult =
        try {
            val roomId = AirbnbUrl.roomId(target)
            val dates = AirbnbUrl.stayDates(target)
            when {
                // The day may have changed since the target was created. The calendar says nothing about past days
                dates != null && isPast(dates) -> unreachable(target, "check-in is in the past")
                // A mistyped year must not request hundreds of months
                dates != null && dates.checkOut >
                    dates.checkIn.plusYears(
                        MAX_YEARS,
                    )
                -> unreachable(target, "stay is too long")
                roomId == null -> checkShareLink(target, dates)
                dates == null -> checkPage(pageClient.fetch(target))
                else -> checkCalendar(roomId, dates) { pageClient.fetch("https://www.airbnb.com/rooms/$roomId") }
            }
        } catch (e: Exception) {
            unreachable(target, "${e.javaClass.simpleName}: ${e.message}")
        }

    /** Only the page behind a share link tells which listing it is, and maybe the dates */
    private fun checkShareLink(
        target: String,
        targetDates: StayDates?,
    ): CheckResult {
        val listingUrl = AirbnbUrl.toListingUrl(target) ?: return unreachable(target, "not a listing link")
        val page = pageClient.fetch(listingUrl)
        val dates = targetDates ?: AirbnbUrl.stayDates(page.url)?.takeUnless(::isPast)
        if (dates == null || page.status != 200 || !AirbnbUrl.isAirbnb(page.url)) return checkPage(page)

        val roomId = AirbnbUrl.roomId(page.url) ?: return unreachable(page.url, "share link leads to no room")
        return checkCalendar(roomId, dates) { page }
    }

    /**
     * @param listingPage the page that tells whether the listing still exists; only called if needed
     */
    private fun checkCalendar(
        roomId: String,
        dates: StayDates,
        listingPage: () -> AirbnbPage,
    ): CheckResult =
        when (val result = calendarClient.fetch(roomId, dates)) {
            is AirbnbCalendarResult.Days -> {
                val status = AirbnbStayRules.evaluate(result.days, dates.checkIn, dates.checkOut)
                if (status == AvailabilityStatus.UNREACHABLE) {
                    unreachable("room $roomId", "calendar is incomplete for ${dates.checkIn} to ${dates.checkOut}")
                } else {
                    CheckResult.Checked(status)
                }
            }

            AirbnbCalendarResult.PermissionDenied -> {
                val page = listingPage()
                refusedOrGone(page) ?: unreachable(page.url, "calendar denied, but page has status ${page.status}")
            }

            // Already logged, once
            AirbnbCalendarResult.OutdatedOperation -> {
                CheckResult.Checked(AvailabilityStatus.UNREACHABLE, "calendar operation id is outdated")
            }

            is AirbnbCalendarResult.Failed -> {
                blocked(result.page)
                    ?: unreachable("room $roomId", "unexpected calendar answer, status ${result.page.status}")
            }
        }

    private fun checkPage(page: AirbnbPage): CheckResult =
        refusedOrGone(page)
            ?: if (page.status == 200 && AirbnbListingParser.parse(page.document) != null) {
                CheckResult.Checked(AvailabilityStatus.LISTED)
            } else {
                unreachable(page.url, "no listing data, status ${page.status}")
            }

    /** The result if the status alone decides, or null */
    private fun refusedOrGone(page: AirbnbPage): CheckResult? =
        when {
            // The status of another website says nothing about Airbnb
            !AirbnbUrl.isAirbnb(page.url) -> unreachable(page.url, "redirected to another website")
            page.status in GONE_STATUSES -> CheckResult.Checked(AvailabilityStatus.GONE, "status ${page.status}")
            else -> blocked(page)
        }

    private fun blocked(page: AirbnbPage): CheckResult.Blocked? {
        if (page.status !in BLOCK_STATUSES || !AirbnbUrl.isAirbnb(page.url)) return null
        val retryAfter = page.header("Retry-After")?.let(::parseRetryAfter)
        log.warn { "Airbnb refused a request with status ${page.status}, Retry-After: $retryAfter" }
        return CheckResult.Blocked("status ${page.status}", retryAfter)
    }

    /** The header contains either seconds or an HTTP date */
    private fun parseRetryAfter(value: String): Duration? {
        val pause =
            if (SECONDS.matches(value.trim())) {
                Duration.ofSeconds(value.trim().toLong())
            } else {
                runCatching { ZonedDateTime.parse(value.trim(), DateTimeFormatter.RFC_1123_DATE_TIME).toInstant() }
                    .getOrNull()
                    ?.let { Duration.between(Instant.now(clock), it) }
            }
        return pause?.takeIf { it.isPositive }
    }

    private fun isPast(dates: StayDates) = dates.checkIn < LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC)

    private fun unreachable(
        what: String,
        reason: String,
    ): CheckResult {
        log.warn { "Could not check Airbnb listing $what: $reason" }
        return CheckResult.Checked(AvailabilityStatus.UNREACHABLE, reason)
    }

    private companion object {
        // Airbnb's own page asks for at most 24 months
        const val MAX_YEARS = 2L

        val GONE_STATUSES = setOf(404, 410)
        val BLOCK_STATUSES = setOf(403, 429, 503)

        // Limited so that adding the pause to the current time cannot overflow
        val SECONDS = Regex("""\d{1,9}""")
    }
}
