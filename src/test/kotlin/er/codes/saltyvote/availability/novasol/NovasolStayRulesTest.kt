package er.codes.saltyvote.availability.novasol

import er.codes.saltyvote.availability.AvailabilityStatus
import er.codes.saltyvote.availability.AvailabilityStatus.UNREACHABLE
import er.codes.saltyvote.scrape.scrapers.NovasolFixtures.aroundBooking
import er.codes.saltyvote.scrape.scrapers.StayDates
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import java.time.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals

class NovasolStayRulesTest {
    private val today = LocalDate.parse("2027-01-15")

    private fun evaluate(
        checkIn: String,
        checkOut: String,
        starts: Map<LocalDate, Int> = aroundBooking,
    ) = NovasolStayRules.evaluate(starts, StayDates(LocalDate.parse(checkIn), LocalDate.parse(checkOut)), today)

    @ParameterizedTest
    @CsvSource(
        // Taken
        "2027-03-10, 2027-03-15, BOOKED",
        // Overlaps with the booking at either end
        "2027-03-08, 2027-03-12, BOOKED",
        "2027-03-13, 2027-03-20, BOOKED",
        // The night before the departure on the first taken day is free
        "2027-03-03, 2027-03-10, NOT_BOOKABLE",
        // Free nights, but no arrival on that day, or too short a stay
        "2027-07-05, 2027-07-12, NOT_BOOKABLE",
        "2027-07-03, 2027-07-07, NOT_BOOKABLE",
        // Free nights of two entries add up
        "2027-07-03, 2027-07-31, NOT_BOOKABLE",
    )
    fun `the calendar tells why a stay cannot be booked`(
        checkIn: String,
        checkOut: String,
        expected: AvailabilityStatus,
    ) {
        assertEquals(expected, evaluate(checkIn, checkOut))
    }

    @ParameterizedTest
    @CsvSource(
        "2028-01-15, 2028-01-16, BOOKED",
        "2028-01-16, 2028-01-23, UNREACHABLE",
        // A night within the 12 months counts, even if the stay goes beyond
        "2028-01-14, 2028-01-23, BOOKED",
    )
    fun `beyond 12 months a missing night says nothing`(
        checkIn: String,
        checkOut: String,
        expected: AvailabilityStatus,
    ) {
        assertEquals(expected, evaluate(checkIn, checkOut))
    }

    @Test
    fun `a calendar without free nights proves nothing`() {
        assertEquals(UNREACHABLE, evaluate("2027-07-03", "2027-07-10", emptyMap()))
        assertEquals(UNREACHABLE, evaluate("2027-07-03", "2027-07-10", mapOf(LocalDate.parse("2027-07-03") to 0)))
    }
}
