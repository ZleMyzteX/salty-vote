package er.codes.saltyvote.availability

/** Asks for a check of the listing behind [link], before it is saved with an option */
data class ListingCheckRequestDto(
    val link: String,
)

/**
 * @param availability only set for [ListingCheckOutcome.CHECKED]
 */
data class ListingCheckDto(
    val outcome: ListingCheckOutcome,
    val availability: OptionAvailabilityDto? = null,
)

enum class ListingCheckOutcome {
    CHECKED,

    /** Unsupported website, no or past dates in the link, or the feature is off */
    NOTHING_TO_CHECK,

    /** No request is possible at the moment. Once the option is saved, it is checked as usual */
    NOT_NOW,
}
