package er.codes.saltyvote.availability.airbnb

import er.codes.saltyvote.availability.AvailabilityChecker
import er.codes.saltyvote.availability.AvailabilityStatus
import er.codes.saltyvote.availability.CheckResult
import er.codes.saltyvote.availability.StayPrice
import er.codes.saltyvote.scrape.scrapers.AirbnbListingParser
import er.codes.saltyvote.scrape.scrapers.AirbnbPage
import er.codes.saltyvote.scrape.scrapers.AirbnbPageClient
import er.codes.saltyvote.scrape.scrapers.AirbnbUrl
import er.codes.saltyvote.scrape.scrapers.StayDates
import er.codes.saltyvote.scrape.scrapers.StayGuests
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Checks Airbnb listings: links with dates against the booking box and, unless that says yes, the calendar. Links
 * without dates are only checked for existence.
 * Sends one request per check if the stay can be booked, at most three, and never retries.
 */
@Component
class AirbnbAvailabilityChecker(
    private val pageClient: AirbnbPageClient,
    private val priceClient: AirbnbPriceClient,
    private val calendarClient: AirbnbCalendarClient,
    private val clock: Clock = Clock.systemUTC(),
) : AvailabilityChecker {
    private val log = KotlinLogging.logger { }

    override val site = AirbnbUrl.SITE

    // The site is supported, so users should know when there is no current answer
    override val showUnreachable = true

    override fun targetOf(
        link: String,
        today: LocalDate,
    ): String? {
        val listingUrl = AirbnbUrl.toListingUrl(link) ?: return null
        val dates = AirbnbUrl.stayDates(link) ?: return listingUrl
        if (dates.checkIn < today) return null
        // The price depends on the guests
        val guests =
            AirbnbUrl.guests(link)?.let {
                listOf("adults" to it.adults, "children" to it.children, "infants" to it.infants, "pets" to it.pets)
                    .filter { (_, count) -> count > 0 }
                    .joinToString("") { (name, count) -> "&$name=$count" }
            }
        return "$listingUrl?check_in=${dates.checkIn}&check_out=${dates.checkOut}${guests.orEmpty()}"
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
                else ->
                    checkStay(roomId, dates, AirbnbUrl.guests(target)) {
                        pageClient.fetch("https://www.airbnb.com/rooms/$roomId")
                    }
            }
        } catch (e: Exception) {
            unreachable(target, "${e.javaClass.simpleName}: ${e.message}")
        }

    /** Only the page behind a share link tells which listing it is, and maybe the dates and guests */
    private fun checkShareLink(
        target: String,
        targetDates: StayDates?,
    ): CheckResult {
        val listingUrl = AirbnbUrl.toListingUrl(target) ?: return unreachable(target, "not a listing link")
        val page = pageClient.fetch(listingUrl)
        val dates = targetDates ?: AirbnbUrl.stayDates(page.url)?.takeUnless(::isPast)
        if (dates == null || page.status != 200 || !AirbnbUrl.isAirbnb(page.url)) return checkPage(page)

        val roomId = AirbnbUrl.roomId(page.url) ?: return unreachable(page.url, "share link leads to no room")
        val guests = AirbnbUrl.guests(target) ?: AirbnbUrl.guests(page.url)
        return checkStay(roomId, dates, guests) { page }
    }

    /**
     * Only a clear yes of the booking box counts. Its no does not reliably tell why, and it can also be about the
     * guests, so everything else is left to the calendar.
     *
     * @param listingPage the page that tells whether the listing still exists; only called if needed
     */
    private fun checkStay(
        roomId: String,
        dates: StayDates,
        guests: StayGuests?,
        listingPage: () -> AirbnbPage,
    ): CheckResult {
        val result =
            try {
                priceClient.fetch(roomId, dates, guests)
            } catch (e: Exception) {
                // The price is an extra: without it, the calendar can still answer
                log.warn {
                    "No answer to the price query for Airbnb room $roomId: ${e.javaClass.simpleName}: ${e.message}"
                }
                null
            }
        return when (result) {
            is AirbnbPriceResult.Bookable -> {
                val nights = ChronoUnit.DAYS.between(dates.checkIn, dates.checkOut).toInt()
                val price = result.total?.let { StayPrice(it, guests?.count, nights) }
                CheckResult.Checked(AvailabilityStatus.FREE, price = price)
            }

            // The calendar would be denied as well
            AirbnbPriceResult.PermissionDenied -> {
                checkDenied(listingPage())
            }

            is AirbnbPriceResult.Failed -> {
                // After a block, no further request may follow
                blocked(result.page) ?: run {
                    log.warn { "Unexpected price answer for Airbnb room $roomId, status ${result.page.status}" }
                    checkCalendar(roomId, dates, listingPage)
                }
            }

            AirbnbPriceResult.NotBookable, AirbnbPriceResult.Off, null -> {
                checkCalendar(roomId, dates, listingPage)
            }
        }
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
                checkDenied(listingPage())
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

    /** Whether the listing is gone, after Airbnb denied a query about it */
    private fun checkDenied(page: AirbnbPage): CheckResult =
        refusedOrGone(page) ?: unreachable(page.url, "query denied, but page has status ${page.status}")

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
