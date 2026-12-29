package er.codes.saltyvote.availability.airbnb

import com.fasterxml.jackson.databind.ObjectMapper
import java.time.LocalDate

/** Calendar days as observed around a booking that starts on 18 May, with a minimum stay of 3 nights */
object AirbnbCalendarFixture {
    val aroundBooking =
        listOf(
            day("2027-05-14"),
            day("2027-05-15"),
            day("2027-05-16", checkin = false),
            day("2027-05-17", checkin = false),
            day("2027-05-18", available = false, checkin = false),
            day("2027-05-19", available = false, checkin = false, checkout = false),
            day("2027-05-20", available = false, checkin = false, checkout = false),
        )

    fun day(
        date: String,
        available: Boolean? = true,
        checkin: Boolean? = true,
        checkout: Boolean? = true,
        minNights: Int? = 3,
        maxNights: Int? = 90,
    ) = AirbnbCalendarDay(LocalDate.parse(date), available, checkin, checkout, minNights, maxNights)

    /** Free days, both ends included */
    fun freeDays(
        from: String,
        to: String,
    ) = LocalDate
        .parse(from)
        .datesUntil(LocalDate.parse(to).plusDays(1))
        .map { day(it.toString()) }
        .toList()

    /** Airbnb's answer to the calendar query */
    fun json(days: List<AirbnbCalendarDay>): String {
        val months =
            days.groupBy { it.date.withDayOfMonth(1) }.map { (month, daysOfMonth) ->
                mapOf(
                    "month" to month.monthValue,
                    "year" to month.year,
                    "days" to
                        daysOfMonth.map {
                            mapOf(
                                "calendarDate" to it.date.toString(),
                                "available" to it.available,
                                "bookable" to it.available,
                                "availableForCheckin" to it.availableForCheckin,
                                "availableForCheckout" to it.availableForCheckout,
                                "minNights" to it.minNights,
                                "maxNights" to it.maxNights,
                            )
                        },
                )
            }
        val calendar = mapOf("pdpAvailabilityCalendar" to mapOf("calendarMonths" to months))
        return ObjectMapper().writeValueAsString(mapOf("data" to mapOf("node" to calendar)))
    }
}
