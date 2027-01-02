package er.codes.saltyvote.availability.airbnb

import com.fasterxml.jackson.databind.JsonNode
import er.codes.saltyvote.availability.AvailabilityProperties
import er.codes.saltyvote.scrape.scrapers.ListingPage
import er.codes.saltyvote.scrape.scrapers.ListingPageClient
import er.codes.saltyvote.scrape.scrapers.StayDates
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.io.IOException
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** Outcome of [AirbnbCalendarClient.fetch] */
sealed interface AirbnbCalendarResult {
    data class Days(
        val days: List<AirbnbCalendarDay>,
    ) : AirbnbCalendarResult

    /** Airbnb does not show the calendar, for example because the listing does not exist */
    data object PermissionDenied : AirbnbCalendarResult

    /** The configured operation id is no longer valid */
    data object OutdatedOperation : AirbnbCalendarResult

    /** Any other answer, including blocks */
    data class Failed(
        val page: ListingPage,
    ) : AirbnbCalendarResult
}

/**
 * Reads a listing's calendar with the query that Airbnb's own listing page sends.
 * It is undocumented and can change at any time.
 */
@Component
class AirbnbCalendarClient(
    pageClient: ListingPageClient,
    private val properties: AvailabilityProperties,
) {
    private val log = KotlinLogging.logger { }
    private val query =
        AirbnbPersistedQuery(pageClient, "StaysPdpAtomicAvailabilityCalendarV2Query") {
            log.error {
                "Airbnb no longer knows the calendar query. Dates that the booking box does not confirm as free " +
                    "cannot be checked until availability.airbnb.calendar-operation-id is updated and the " +
                    "application restarted"
            }
        }

    /**
     * Requests the months from arrival to departure.
     *
     * @throws IOException if there is no complete answer
     */
    fun fetch(
        roomId: String,
        dates: StayDates,
    ): AirbnbCalendarResult {
        val airbnb = properties.airbnb
        return when (val result = query.send(airbnb.calendarOperationId, airbnb.apiKey, variables(roomId, dates))) {
            is AirbnbQueryResult.Answer -> {
                val months = result.json.at("/data/node/pdpAvailabilityCalendar/calendarMonths")
                if (months.isArray) {
                    AirbnbCalendarResult.Days(months.flatMap { it.path("days") }.mapNotNull(::toDay))
                } else {
                    AirbnbCalendarResult.Failed(result.page)
                }
            }

            AirbnbQueryResult.PermissionDenied -> AirbnbCalendarResult.PermissionDenied

            AirbnbQueryResult.OutdatedOperation -> AirbnbCalendarResult.OutdatedOperation

            is AirbnbQueryResult.Failed -> AirbnbCalendarResult.Failed(result.page)
        }
    }

    private fun variables(
        roomId: String,
        dates: StayDates,
    ): Map<String, Any?> {
        val first = YearMonth.from(dates.checkIn)
        val count = ChronoUnit.MONTHS.between(first, YearMonth.from(dates.checkOut)) + 1
        return mapOf(
            "listingId" to AirbnbPersistedQuery.listingId(roomId),
            "input" to
                mapOf(
                    "month" to first.monthValue,
                    "year" to first.year,
                    "count" to count,
                    "returnPropertyLevelCalendarIfApplicable" to false,
                ),
        )
    }

    private fun toDay(day: JsonNode): AirbnbCalendarDay? {
        fun flag(name: String) = day.path(name).takeIf { it.isBoolean }?.booleanValue()

        fun number(name: String) = day.path(name).takeIf { it.isInt }?.intValue()

        return AirbnbCalendarDay(
            date = runCatching { LocalDate.parse(day.path("calendarDate").asText()) }.getOrNull() ?: return null,
            available = flag("available"),
            availableForCheckin = flag("availableForCheckin"),
            availableForCheckout = flag("availableForCheckout"),
            minNights = number("minNights"),
            maxNights = number("maxNights"),
        )
    }
}
