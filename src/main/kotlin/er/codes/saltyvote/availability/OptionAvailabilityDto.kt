package er.codes.saltyvote.availability

import java.math.BigDecimal
import java.time.OffsetDateTime

/**
 * The last check of an option's listing. Only sent if the UI should show a dot.
 */
data class OptionAvailabilityDto(
    val status: AvailabilityStatus,
    val checkedAt: OffsetDateTime,
    val price: StayPriceDto? = null,
)

/**
 * What the website charges for the stay in the link, as of the check.
 *
 * @param total in EUR, for the whole stay including taxes and fees
 * @param guests adults and children the price is for; null if the link does not say, it is then for one guest
 */
data class StayPriceDto(
    val total: BigDecimal,
    val guests: Int?,
    val nights: Int,
)
