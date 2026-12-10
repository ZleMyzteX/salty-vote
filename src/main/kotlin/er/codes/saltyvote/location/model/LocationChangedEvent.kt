package er.codes.saltyvote.location.model

/**
 * The coordinates of an option changed, so its route has to be computed again.
 */
data class LocationChangedEvent(
    val voteOptionId: Long,
)
