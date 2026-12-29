package er.codes.saltyvote.availability.airbnb

import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import er.codes.saltyvote.availability.AvailabilityProperties
import er.codes.saltyvote.scrape.scrapers.AirbnbPage
import er.codes.saltyvote.scrape.scrapers.AirbnbPageClient
import er.codes.saltyvote.scrape.scrapers.StayDates
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Component
import java.io.IOException
import java.net.URLEncoder
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.util.Base64
import java.util.concurrent.atomic.AtomicBoolean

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
        val page: AirbnbPage,
    ) : AirbnbCalendarResult
}

/**
 * Reads a listing's calendar with the query that Airbnb's own listing page sends.
 * It is undocumented and can change at any time.
 */
@Component
class AirbnbCalendarClient(
    private val pageClient: AirbnbPageClient,
    private val properties: AvailabilityProperties,
) {
    private val log = KotlinLogging.logger { }
    private val objectMapper = ObjectMapper()

    // Only a new configuration helps, and that needs a restart
    private val outdated = AtomicBoolean(false)

    /**
     * Requests the months from arrival to departure.
     *
     * @throws IOException if there is no complete answer
     */
    fun fetch(
        roomId: String,
        dates: StayDates,
    ): AirbnbCalendarResult {
        if (outdated.get()) return AirbnbCalendarResult.OutdatedOperation

        val page = pageClient.fetch(url(roomId, dates), mapOf("X-Airbnb-API-Key" to properties.airbnb.apiKey))
        // An answer that is not JSON has no fields
        val json = runCatching { objectMapper.readTree(page.body) }.getOrNull() ?: objectMapper.missingNode()

        if ("persisted_query_not_found" in json.findValuesAsText("error_type")) {
            if (outdated.compareAndSet(false, true)) {
                log.error {
                    "Airbnb no longer knows the calendar query. Links with dates cannot be checked until " +
                        "availability.airbnb.calendar-operation-id is updated and the application restarted"
                }
            }
            return AirbnbCalendarResult.OutdatedOperation
        }
        if (page.status != 200) return AirbnbCalendarResult.Failed(page)

        val errors = json.path("errors")
        if (errors.any { it.path("extensions").path("errorType").asText() == "PERMISSION_DENIED" }) {
            return AirbnbCalendarResult.PermissionDenied
        }
        val months = json.at("/data/node/pdpAvailabilityCalendar/calendarMonths")
        if (!errors.isEmpty || !months.isArray) return AirbnbCalendarResult.Failed(page)

        return AirbnbCalendarResult.Days(months.flatMap { it.path("days") }.mapNotNull(::toDay))
    }

    private fun url(
        roomId: String,
        dates: StayDates,
    ): String {
        val first = YearMonth.from(dates.checkIn)
        val count = ChronoUnit.MONTHS.between(first, YearMonth.from(dates.checkOut)) + 1
        val listingId = Base64.getEncoder().encodeToString("DemandStayListing:$roomId".toByteArray())
        val operationId = properties.airbnb.calendarOperationId

        val variables =
            mapOf(
                "listingId" to listingId,
                "input" to
                    mapOf(
                        "month" to first.monthValue,
                        "year" to first.year,
                        "count" to count,
                        "returnPropertyLevelCalendarIfApplicable" to false,
                    ),
            )
        val extensions = mapOf("persistedQuery" to mapOf("version" to 1, "sha256Hash" to operationId))

        return "https://www.airbnb.com/api/v3/$OPERATION/$operationId?operationName=$OPERATION&locale=en&currency=EUR" +
            "&variables=${encode(variables)}&extensions=${encode(extensions)}"
    }

    private fun encode(value: Any): String = URLEncoder.encode(objectMapper.writeValueAsString(value), Charsets.UTF_8)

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

    private companion object {
        const val OPERATION = "StaysPdpAtomicAvailabilityCalendarV2Query"
    }
}
