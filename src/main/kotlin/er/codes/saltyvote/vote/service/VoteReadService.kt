package er.codes.saltyvote.vote.service

import com.fasterxml.jackson.databind.ObjectMapper
import er.codes.saltyvote.auth.model.UserEntity
import er.codes.saltyvote.auth.repository.UserDao
import er.codes.saltyvote.availability.AvailabilityReadService
import er.codes.saltyvote.jooq.tables.daos.VoteOptionsDao
import er.codes.saltyvote.jooq.tables.daos.VotesDao
import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.jooq.tables.pojos.Votes
import er.codes.saltyvote.location.service.LocationService
import er.codes.saltyvote.vote.model.AirbnbVoteOptionData
import er.codes.saltyvote.vote.model.AirbnbVoteOptionEnrichedDto
import er.codes.saltyvote.vote.model.AirbnbVoteOptionResponseDto
import er.codes.saltyvote.vote.model.VoteListDto
import er.codes.saltyvote.vote.model.VoteListWithRelationshipDto
import er.codes.saltyvote.vote.model.VoteWithAirbnbOptionsDto
import er.codes.saltyvote.vote.model.VoteWithEnrichedAirbnbOptionsDto
import org.springframework.http.HttpStatus
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
import java.util.UUID

@Service
class VoteReadService(
    private val voteDao: VotesDao,
    private val voteOptionsDao: VoteOptionsDao,
    private val objectMapper: ObjectMapper,
    private val voteCollaboratorService: VoteCollaboratorService,
    private val voteExternalDataService: VoteExternalDataService,
    private val userDao: UserDao,
    private val locationService: LocationService,
    private val availabilityReadService: AvailabilityReadService,
    private val optionPictureService: OptionPictureService,
) {
    fun getAirbnbVoteById(voteId: Long): VoteWithAirbnbOptionsDto {
        val vote =
            voteDao.fetchOneById(voteId)
                ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Vote not found")

        val access = getAccess(vote)
        val options = voteOptionsDao.fetchByVoteId(voteId)
        val usernames = access.creatorUsernames(options)

        return VoteWithAirbnbOptionsDto(
            id = vote.id!!,
            title = vote.title!!,
            description = vote.description,
            voteType = vote.voteType!!,
            allowMultiVote = vote.allowMulti!!,
            allowAnonymousVote = vote.allowAnonymous!!,
            done = vote.done!!,
            isCreator = access.isCreator,
            isCollaborator = access.isCollaborator,
            communityVote = vote.community == true,
            canAddOptions = access.canAddOptions,
            options =
                options.map { option ->
                    val airbnbData =
                        option.data?.let {
                            objectMapper.readValue(it.data(), AirbnbVoteOptionData::class.java)
                        }
                    AirbnbVoteOptionResponseDto(
                        id = option.id!!,
                        label = option.label!!,
                        data = airbnbData,
                        isMine = access.isMine(option),
                        canEdit = access.canEdit(option),
                        createdByUsername = usernames[option.createdBy],
                    )
                },
        )
    }

    /**
     * Get Airbnb vote with enriched external data (scraped information)
     */
    fun getEnrichedAirbnbVoteById(voteId: Long): VoteWithEnrichedAirbnbOptionsDto {
        val vote =
            voteDao.fetchOneById(voteId)
                ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Vote not found")

        val access = getAccess(vote)
        val options = voteOptionsDao.fetchByVoteId(voteId)
        val usernames = access.creatorUsernames(options)
        val optionIds = options.mapNotNull { it.id }

        // Fetch all external data in one go
        val externalDataMap = voteExternalDataService.getExternalDataForOptions(optionIds)
        val locations = locationService.getLocationsForOptions(optionIds)
        val availability = availabilityReadService.forOptions(vote, options)
        val uploadedPictures = optionPictureService.versionsOf(optionIds)

        // Shuffle options for random ordering when voting (not for creators/collaborators who are managing)
        val displayOptions = if (!access.isManager) options.shuffled() else options

        return VoteWithEnrichedAirbnbOptionsDto(
            id = vote.id!!,
            title = vote.title!!,
            description = vote.description,
            voteType = vote.voteType!!,
            allowMultiVote = vote.allowMulti!!,
            allowAnonymousVote = vote.allowAnonymous!!,
            done = vote.done!!,
            isCreator = access.isCreator,
            isCollaborator = access.isCollaborator,
            communityVote = vote.community == true,
            canAddOptions = access.canAddOptions,
            vacationStart = vote.vacationStart,
            vacationEnd = vote.vacationEnd,
            options =
                displayOptions.map { option ->
                    val airbnbData =
                        option.data?.let {
                            objectMapper.readValue(it.data(), AirbnbVoteOptionData::class.java)
                        }
                    AirbnbVoteOptionEnrichedDto(
                        id = option.id!!,
                        label = option.label!!,
                        data = airbnbData,
                        externalData = externalDataMap[option.id],
                        location = locations[option.id],
                        availability = availability[option.id],
                        uploadedPictureVersion = uploadedPictures[option.id],
                        isMine = access.isMine(option),
                        canEdit = access.canEdit(option),
                        createdByUsername = usernames[option.createdBy],
                    )
                },
        )
    }

    fun getAllVotes(): List<VoteListDto> =
        voteDao.findAll().map { vote ->
            VoteListDto(
                id = vote.id!!,
                title = vote.title!!,
                description = vote.description,
            )
        }

    fun getMyVotes(): List<VoteListDto> {
        val currentUser = getCurrentUserOrThrow()
        return voteDao.fetchByCreatorId(currentUser.id).map { vote ->
            VoteListDto(
                id = vote.id!!,
                title = vote.title!!,
                description = vote.description,
            )
        }
    }

    fun getAllVotesWithRelationship(): List<VoteListWithRelationshipDto> {
        val currentUser = getCurrentUser()
        val allVotes = voteDao.findAll()

        // If no user is authenticated, return all votes with false flags
        if (currentUser == null) {
            return allVotes.map { vote ->
                VoteListWithRelationshipDto(
                    id = vote.id!!,
                    title = vote.title!!,
                    description = vote.description,
                    isCreator = false,
                    isCollaborator = false,
                )
            }
        }

        // Efficiently get all vote IDs where user is a collaborator
        val collaboratorVoteIds = voteCollaboratorService.getVoteIdsWhereUserIsCollaborator(currentUser.id)

        return allVotes.map { vote ->
            VoteListWithRelationshipDto(
                id = vote.id!!,
                title = vote.title!!,
                description = vote.description,
                isCreator = vote.creatorId == currentUser.id,
                isCollaborator = collaboratorVoteIds.contains(vote.id),
            )
        }
    }

    /**
     * Per-request view of what the current user may do with a vote and its options.
     * Mirrors the checks in [VoteCollaboratorService], but resolves the manager status only once.
     */
    private inner class VoteAccess(
        vote: Votes,
        private val userId: UUID?,
        val isCreator: Boolean,
        val isCollaborator: Boolean,
    ) {
        val isManager = isCreator || isCollaborator
        private val openCommunity = voteCollaboratorService.isOpenCommunityVote(vote)
        val canAddOptions = userId != null && (isManager || openCommunity)

        fun isMine(option: VoteOptions) = userId != null && option.createdBy == userId

        fun canEdit(option: VoteOptions) = isManager || (openCommunity && isMine(option))

        // Usernames of option authors, only revealed to managers
        fun creatorUsernames(options: List<VoteOptions>): Map<UUID, String> =
            if (!isManager) {
                emptyMap()
            } else {
                options
                    .mapNotNull { it.createdBy }
                    .distinct()
                    .mapNotNull { id -> userDao.findById(id)?.let { id to it.username } }
                    .toMap()
            }
    }

    private fun getAccess(vote: Votes): VoteAccess {
        val currentUser = getCurrentUser()
        return VoteAccess(
            vote = vote,
            userId = currentUser?.id,
            isCreator = vote.creatorId == currentUser?.id,
            isCollaborator = currentUser?.let { voteCollaboratorService.isCollaborator(vote.id!!, it.id) } ?: false,
        )
    }

    private fun getCurrentUser(): UserEntity? {
        val authentication = SecurityContextHolder.getContext().authentication
        return if (authentication?.principal is UserEntity) {
            authentication.principal as UserEntity
        } else {
            null
        }
    }

    private fun getCurrentUserOrThrow(): UserEntity =
        getCurrentUser()
            ?: throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not authenticated")
}
