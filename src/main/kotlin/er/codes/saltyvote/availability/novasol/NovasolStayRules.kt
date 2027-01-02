package er.codes.saltyvote.availability.novasol

import er.codes.saltyvote.availability.AvailabilityStatus
import er.codes.saltyvote.scrape.scrapers.StayDates
import java.time.LocalDate

/**
 * Decides from the calendar why a stay cannot be booked. Only for stays that were not confirmed as free.
 */
object NovasolStayRules {
    // About as far as the calendar was seen to reach
    private const val CALENDAR_MONTHS = 12L

    /**
     * @param starts the possible arrival days and how many nights are free from each
     */
    fun evaluate(
        starts: Map<LocalDate, Int>,
        stay: StayDates,
        today: LocalDate,
    ): AvailabilityStatus {
        // An unknown house has an empty calendar, so one without any free night proves nothing
        if (starts.values.none { it > 0 }) return AvailabilityStatus.UNREACHABLE

        val firstTaken =
            generateSequence(stay.checkIn) { it.plusDays(1) }
                .takeWhile { it < stay.checkOut }
                .firstOrNull { night -> starts.none { (start, count) -> night.isFreeFrom(start, count) } }
                ?: return AvailabilityStatus.NOT_BOOKABLE

        return if (firstTaken <= today.plusMonths(CALENDAR_MONTHS)) {
            AvailabilityStatus.BOOKED
        } else {
            // The calendar may not reach that far
            AvailabilityStatus.UNREACHABLE
        }
    }

    private fun LocalDate.isFreeFrom(
        start: LocalDate,
        nights: Int,
    ) = this >= start && this < start.plusDays(nights.toLong())
}
