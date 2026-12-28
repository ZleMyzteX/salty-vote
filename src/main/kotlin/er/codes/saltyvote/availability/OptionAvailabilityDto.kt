package er.codes.saltyvote.availability

import java.time.OffsetDateTime

/**
 * The last check of an option's listing. Only sent if the UI should show a dot.
 */
data class OptionAvailabilityDto(
    val status: AvailabilityStatus,
    val checkedAt: OffsetDateTime,
)
