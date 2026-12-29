package er.codes.saltyvote.vote.model

import er.codes.saltyvote.jooq.enums.VoteType
import java.time.LocalDate

data class CreateAirbnbVoteDto(
    val title: String,
    val description: String?,
    val voteType: VoteType,
    val allowMultiVote: Boolean,
    val allowAnonymousVote: Boolean,
    val done: Boolean,
    // Only evaluated on creation; everyone may add (and edit their own) options
    val communityVote: Boolean = false,
    // Only evaluated on creation, changed through their own endpoint; either both or none
    val vacationStart: LocalDate? = null,
    val vacationEnd: LocalDate? = null,
    val options: List<AirbnbVoteOptionDto>,
)

/**
 * The dates of the trip, either both or none. None clears them.
 */
data class VacationDatesDto(
    val vacationStart: LocalDate? = null,
    val vacationEnd: LocalDate? = null,
)

data class VoteListDto(
    val id: Long,
    val title: String,
    val description: String?,
)

data class VoteListWithRelationshipDto(
    val id: Long,
    val title: String,
    val description: String?,
    val isCreator: Boolean,
    val isCollaborator: Boolean,
)
