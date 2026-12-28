package er.codes.saltyvote.availability.airbnb

import er.codes.saltyvote.availability.AvailabilityStatus
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** A day of Airbnb's calendar. Fields are null if the answer does not contain them. */
data class AirbnbCalendarDay(
    val date: LocalDate,
    /** Whether the night starting on this day is free */
    val available: Boolean?,
    val availableForCheckin: Boolean?,
    val availableForCheckout: Boolean?,
    val minNights: Int?,
    val maxNights: Int?,
)

/**
 * Decides from the calendar whether a stay can be booked.
 */
object AirbnbStayRules {
    /**
     * A field that a rule needs but the calendar does not contain makes the answer unreliable.
     */
    fun evaluate(
        days: Collection<AirbnbCalendarDay>,
        checkIn: LocalDate,
        checkOut: LocalDate,
    ): AvailabilityStatus {
        val byDate = days.associateBy { it.date }
        val nightCount = ChronoUnit.DAYS.between(checkIn, checkOut)
        val nights = (0 until nightCount).map { byDate[checkIn.plusDays(it)] ?: return AvailabilityStatus.UNREACHABLE }
        // Another guest may arrive on the check-out day, so whether its night is free does not matter
        val departure = byDate[checkOut] ?: return AvailabilityStatus.UNREACHABLE

        val nightsFree = nights.map { it.available ?: return AvailabilityStatus.UNREACHABLE }
        if (false in nightsFree) return AvailabilityStatus.BOOKED

        val arrival = nights.firstOrNull() ?: return AvailabilityStatus.UNREACHABLE
        val canArrive = arrival.availableForCheckin ?: return AvailabilityStatus.UNREACHABLE
        val canDepart = departure.availableForCheckout ?: return AvailabilityStatus.UNREACHABLE
        val minNights = arrival.minNights ?: return AvailabilityStatus.UNREACHABLE
        val maxNights = arrival.maxNights ?: return AvailabilityStatus.UNREACHABLE

        return if (canArrive && canDepart && nightCount in minNights..maxNights) {
            AvailabilityStatus.FREE
        } else {
            AvailabilityStatus.NOT_BOOKABLE
        }
    }
}
