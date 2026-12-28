package er.codes.saltyvote.availability.airbnb

import er.codes.saltyvote.availability.AvailabilityStatus
import er.codes.saltyvote.availability.AvailabilityStatus.BOOKED
import er.codes.saltyvote.availability.AvailabilityStatus.FREE
import er.codes.saltyvote.availability.AvailabilityStatus.NOT_BOOKABLE
import er.codes.saltyvote.availability.AvailabilityStatus.UNREACHABLE
import er.codes.saltyvote.availability.airbnb.AirbnbCalendarFixture.aroundBooking
import er.codes.saltyvote.availability.airbnb.AirbnbCalendarFixture.day
import er.codes.saltyvote.availability.airbnb.AirbnbCalendarFixture.freeDays
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class AirbnbStayRulesTest {
    private fun evaluate(
        days: List<AirbnbCalendarDay>,
        checkIn: String,
        checkOut: String,
    ): AvailabilityStatus = AirbnbStayRules.evaluate(days, LocalDate.parse(checkIn), LocalDate.parse(checkOut))

    /** Four free days from 3 to 6 July, with one of them replaced */
    private fun july(replacement: AirbnbCalendarDay) =
        evaluate(
            freeDays("2027-07-03", "2027-07-06").map { if (it.date == replacement.date) replacement else it },
            "2027-07-03",
            "2027-07-06",
        )

    @Test
    fun `check-out on the arrival day of another guest is free`() {
        assertEquals(FREE, evaluate(aroundBooking, "2027-05-15", "2027-05-18"))
    }

    @Test
    fun `a taken night is booked`() {
        assertEquals(BOOKED, evaluate(aroundBooking, "2027-05-15", "2027-05-19"))
        assertEquals(BOOKED, evaluate(aroundBooking, "2027-05-18", "2027-05-20"))
    }

    @Test
    fun `free nights without permitted arrival are not bookable`() {
        assertEquals(NOT_BOOKABLE, evaluate(aroundBooking, "2027-05-16", "2027-05-18"))
        assertEquals(NOT_BOOKABLE, july(day("2027-07-03", checkin = false)))
    }

    @Test
    fun `free nights without permitted departure are not bookable`() {
        assertEquals(NOT_BOOKABLE, july(day("2027-07-06", checkout = false)))
    }

    @Test
    fun `the length of stay is limited by the arrival day, limits included`() {
        assertEquals(FREE, july(day("2027-07-03", minNights = 3, maxNights = 3)))
        assertEquals(NOT_BOOKABLE, july(day("2027-07-03", minNights = 4)))
        assertEquals(NOT_BOOKABLE, july(day("2027-07-03", minNights = 1, maxNights = 2)))
        assertEquals(FREE, july(day("2027-07-04", minNights = 7)))
    }

    @Test
    fun `a missing day is no reliable answer, even if another night is taken`() {
        val days = freeDays("2027-07-03", "2027-07-06")

        days.forEach {
            assertEquals(
                UNREACHABLE,
                evaluate(days - it, "2027-07-03", "2027-07-06"),
                "without ${it.date}",
            )
        }
        assertEquals(UNREACHABLE, evaluate(aroundBooking, "2027-05-18", "2027-05-21"))
        assertEquals(UNREACHABLE, evaluate(emptyList(), "2027-07-03", "2027-07-06"))
    }

    @Test
    fun `a missing field that a rule needs is no reliable answer`() {
        assertEquals(UNREACHABLE, july(day("2027-07-04", available = null)))
        assertEquals(UNREACHABLE, july(day("2027-07-03", checkin = null)))
        assertEquals(UNREACHABLE, july(day("2027-07-06", checkout = null)))
        assertEquals(UNREACHABLE, july(day("2027-07-03", minNights = null)))
        assertEquals(UNREACHABLE, july(day("2027-07-03", maxNights = null)))
    }

    @Test
    fun `missing fields that no rule needs do not matter`() {
        assertEquals(FREE, july(day("2027-07-04", checkin = null, checkout = null, minNights = null, maxNights = null)))
        assertEquals(
            FREE,
            july(day("2027-07-06", available = null, checkin = null, minNights = null, maxNights = null)),
        )
        // Booked is decided before the length of stay
        assertEquals(BOOKED, july(day("2027-07-03", available = false, minNights = null, maxNights = null)))
    }

    @Test
    fun `stays can cross months and years`() {
        assertEquals(FREE, evaluate(freeDays("2027-07-28", "2027-08-04"), "2027-07-28", "2027-08-04"))
        assertEquals(FREE, evaluate(freeDays("2027-12-28", "2028-01-04"), "2027-12-28", "2028-01-04"))
    }
}
