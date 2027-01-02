package er.codes.saltyvote.vote.model

import er.codes.saltyvote.availability.OptionAvailabilityDto
import er.codes.saltyvote.location.model.OptionLocationDto
import java.math.BigDecimal
import java.time.LocalDate

/**
 * DTO for scraped external Airbnb data
 */
data class AirbnbExternalDataDto(
    val title: String?,
    val reviewCount: BigDecimal?,
    val starRating: BigDecimal?,
    val pictureUrl: String?,
    val hasPictureDownloaded: Boolean = false,
    val sourceUrl: String?,
)

/**
 * Enhanced vote option response that includes both user-provided data and scraped external data
 */
data class AirbnbVoteOptionEnrichedDto(
    val id: Long,
    val label: String,
    val data: AirbnbVoteOptionData?,
    val externalData: AirbnbExternalDataDto?,
    val isMine: Boolean,
    val canEdit: Boolean,
    // Only filled for managers (creator/collaborators)
    val createdByUsername: String?,
    // Null until the listing yielded a location or a user set one
    val location: OptionLocationDto? = null,
    // Null means no dot: not supported, not checked yet, nothing to check, or switched off
    val availability: OptionAvailabilityDto? = null,
    // Changes with every upload, so that browsers load the new picture; null without an uploaded one
    val uploadedPictureVersion: Long? = null,
)

/**
 * Enhanced vote response with external Airbnb data
 */
data class VoteWithEnrichedAirbnbOptionsDto(
    val id: Long,
    val title: String,
    val description: String?,
    val voteType: er.codes.saltyvote.jooq.enums.VoteType,
    val allowMultiVote: Boolean,
    val allowAnonymousVote: Boolean,
    val done: Boolean,
    val isCreator: Boolean,
    val isCollaborator: Boolean,
    val communityVote: Boolean,
    val canAddOptions: Boolean,
    // Information about the trip only, either both or none; never affects the state of the vote
    val vacationStart: LocalDate? = null,
    val vacationEnd: LocalDate? = null,
    val options: List<AirbnbVoteOptionEnrichedDto>,
)
