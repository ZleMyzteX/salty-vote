package er.codes.saltyvote.availability.novasol

import er.codes.saltyvote.availability.AvailabilityChecker
import er.codes.saltyvote.availability.AvailabilityStatus
import er.codes.saltyvote.availability.CheckResult
import er.codes.saltyvote.availability.StayPrice
import er.codes.saltyvote.scrape.scrapers.ListingPage
import er.codes.saltyvote.scrape.scrapers.ListingPageClient
import er.codes.saltyvote.scrape.scrapers.NovasolListingParser
import er.codes.saltyvote.scrape.scrapers.NovasolUrl
import er.codes.saltyvote.scrape.scrapers.StayDates
import er.codes.saltyvote.scrape.scrapers.StayGuests
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

/**
 * Checks Novasol houses: links with dates against the saleability query and, unless that says yes, the calendar. Links
 * without dates are only checked for existence.
 * Sends one request per check if the stay can be booked, at most two, and never retries.
 */
@Component
class NovasolAvailabilityChecker(
    private val pageClient: ListingPageClient,
    private val client: NovasolClient,
    private val clock: Clock = Clock.systemUTC(),
) : AvailabilityChecker {
    private val log = KotlinLogging.logger { }

    override val site = NovasolUrl.SITE

    // The site is supported, so users should know when there is no current answer
    override val showUnreachable = true

    override fun targetOf(
        link: String,
        today: LocalDate,
    ): String? {
        val listingUrl = NovasolUrl.toListingUrl(link) ?: return null
        val dates = NovasolUrl.stayDates(link) ?: return listingUrl
        if (dates.checkIn < today) return null
        // The price depends on the guests, and the page assumes some if the link names none
        val guests = NovasolUrl.guests(link)
        val guestParameters =
            listOf("adult" to guests.adults, "child" to guests.children, "pets" to guests.pets)
                .filter { (_, count) -> count > 0 }
                .joinToString("") { (name, count) -> "&$name=$count" }
        val start = NovasolUrl.DATE_FORMAT.format(dates.checkIn)
        return "$listingUrl?start=$start&nights=${nights(dates)}$guestParameters"
    }

    override fun hasDates(target: String): Boolean = NovasolUrl.stayDates(target) != null

    override fun check(target: String): CheckResult =
        try {
            val code = NovasolUrl.propertyCode(target)
            val dates = NovasolUrl.stayDates(target)
            when {
                code == null -> unreachable(target, "not a holiday home link")
                dates == null -> checkPage(pageClient.fetch(target))
                // The day may have changed since the target was created
                dates.checkIn < today() -> unreachable(target, "check-in is in the past")
                else -> checkStay(code, dates, NovasolUrl.guests(target))
            }
        } catch (e: Exception) {
            unreachable(target, "${e.javaClass.simpleName}: ${e.message}")
        }

    /**
     * Only a clear yes of the saleability query counts. Its no does not tell why, so the calendar has to.
     */
    private fun checkStay(
        code: String,
        dates: StayDates,
        guests: StayGuests,
    ): CheckResult {
        val nights = nights(dates)
        // Novasol refuses to price longer stays
        if (nights > MAX_PRICED_NIGHTS) return checkCalendar(code, dates, guests)

        return when (val result = client.saleability(code, dates.checkIn, nights, guests)) {
            is NovasolSaleability.Saleable -> {
                val price = result.price?.let { StayPrice(it, guests.count, nights) }
                CheckResult.Checked(AvailabilityStatus.FREE, price = price)
            }

            NovasolSaleability.NotSaleable -> {
                checkCalendar(code, dates, guests)
            }

            NovasolSaleability.UnknownHouse -> {
                CheckResult.Checked(AvailabilityStatus.GONE, "unknown property code")
            }

            is NovasolSaleability.Failed -> {
                failed(result.page)
            }
        }
    }

    private fun checkCalendar(
        code: String,
        dates: StayDates,
        guests: StayGuests,
    ): CheckResult =
        when (val result = client.calendar(code, guests.adults)) {
            is NovasolCalendar.Starts -> {
                val status = NovasolStayRules.evaluate(result.freeNights, dates, today())
                if (status == AvailabilityStatus.UNREACHABLE) {
                    unreachable("house $code", "calendar says nothing about ${dates.checkIn} to ${dates.checkOut}")
                } else {
                    CheckResult.Checked(status)
                }
            }

            is NovasolCalendar.Failed -> {
                failed(result.page)
            }
        }

    private fun checkPage(page: ListingPage): CheckResult =
        when {
            // The status of another website says nothing about Novasol
            !NovasolUrl.matches(page.url) -> failed(page)
            page.status in GONE_STATUSES -> CheckResult.Checked(AvailabilityStatus.GONE, "status ${page.status}")
            page.status == 200 && NovasolListingParser.parse(page.document) != null ->
                CheckResult.Checked(AvailabilityStatus.LISTED)
            else -> failed(page)
        }

    /** An answer that is not the expected one: a block, or else no answer */
    private fun failed(page: ListingPage): CheckResult {
        if (!NovasolUrl.matches(page.url)) return unreachable(page.url, "redirected to another website")
        val block = page.block(clock.instant(), NovasolUrl)
        if (block == null) return unreachable(page.url, "unexpected answer, status ${page.status}")
        log.warn { "Novasol refused a request: ${block.detail}, Retry-After: ${block.retryAfter}" }
        return CheckResult.Blocked(block.detail, block.retryAfter)
    }

    private fun nights(dates: StayDates) = ChronoUnit.DAYS.between(dates.checkIn, dates.checkOut).toInt()

    private fun today() = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC)

    private fun unreachable(
        what: String,
        reason: String,
    ): CheckResult {
        log.warn { "Could not check Novasol listing $what: $reason" }
        return CheckResult.Checked(AvailabilityStatus.UNREACHABLE, reason)
    }

    private companion object {
        const val MAX_PRICED_NIGHTS = 28

        val GONE_STATUSES = setOf(404, 410)
    }
}
