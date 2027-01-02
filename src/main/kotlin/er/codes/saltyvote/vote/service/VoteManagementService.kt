package er.codes.saltyvote.vote.service

import com.fasterxml.jackson.databind.ObjectMapper
import er.codes.saltyvote.auth.model.UserEntity
import er.codes.saltyvote.history.model.events.VoteCreatedEvent
import er.codes.saltyvote.jooq.tables.daos.VoteOptionExternalDataDao
import er.codes.saltyvote.jooq.tables.daos.VoteOptionsDao
import er.codes.saltyvote.jooq.tables.daos.VotesDao
import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.jooq.tables.pojos.Votes
import er.codes.saltyvote.jooq.tables.references.VOTE_OPTION_EXTERNAL_DATA
import er.codes.saltyvote.location.service.LocationService
import er.codes.saltyvote.scrape.model.ScrapeDataEvent
import er.codes.saltyvote.scrape.scrapers.AirbnbUrl
import er.codes.saltyvote.scrape.scrapers.ListingSites
import er.codes.saltyvote.scrape.scrapers.NovasolUrl
import er.codes.saltyvote.scrape.service.ScrapeRetryService
import er.codes.saltyvote.scrape.service.ScrapeService
import er.codes.saltyvote.vote.model.AirbnbVoteOptionData
import er.codes.saltyvote.vote.model.AirbnbVoteOptionDto
import er.codes.saltyvote.vote.model.CreateAirbnbVoteDto
import er.codes.saltyvote.vote.model.UpdateVoteOptionDto
import er.codes.saltyvote.vote.model.VacationDatesDto
import er.codes.saltyvote.vote.model.getAirbnbLink
import org.jooq.DSLContext
import org.jooq.JSONB
import org.springframework.context.ApplicationEventPublisher
import org.springframework.http.HttpStatus
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.server.ResponseStatusException
import java.net.URI
import java.time.LocalDate

@Service
class VoteManagementService(
    private val voteDao: VotesDao,
    private val voteOptionsDao: VoteOptionsDao,
    private val voteOptionExternalDataDao: VoteOptionExternalDataDao,
    private val scrapeService: ScrapeService,
    private val scrapeRetryService: ScrapeRetryService,
    private val voteCollaboratorService: VoteCollaboratorService,
    private val objectMapper: ObjectMapper,
    private val applicationEventPublisher: ApplicationEventPublisher,
    private val locationService: LocationService,
    private val dsl: DSLContext,
) {
    @Transactional
    fun createAirbnbVote(req: CreateAirbnbVoteDto): Long {
        val currentUser = getCurrentUserOrThrow()
        req.options.forEach {
            validateOption(it.label, it.airbnbLink)
            validateListingLink(it.airbnbLink)
        }
        validateVacationDates(req.vacationStart, req.vacationEnd)

        val newVote =
            Votes(
                title = req.title,
                creatorId = currentUser.id,
                description = req.description,
                voteType = req.voteType,
                allowMulti = req.allowMultiVote,
                allowAnonymous = req.allowAnonymousVote,
                done = req.done,
                community = req.communityVote,
                vacationStart = req.vacationStart,
                vacationEnd = req.vacationEnd,
            )

        voteDao.insert(newVote)

        val voteId =
            newVote.id
                ?: throw ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Failed to create vote")

        val createdOptions = mutableListOf<VoteOptions>()
        req.options.forEach { option ->
            val voteOption =
                VoteOptions(
                    voteId = voteId,
                    label = option.label,
                    data =
                        JSONB.valueOf(
                            objectMapper.writeValueAsString(option.getAirbnbData()),
                        ),
                    createdBy = currentUser.id,
                )
            voteOptionsDao.insert(voteOption)
            createdOptions.add(voteOption)
        }

        /* TODO: Fix, broken
        applicationEventPublisher.publishEvent(
            VoteCreatedEvent(
                voteTitle = newVote.title!!,
                voteId = voteId,
                creatorId = currentUser.id,
                vote = newVote,
                options = createdOptions,
            ),
        )*/

        createdOptions.forEach {
            val airbnbLink = it.getAirbnbLink()

            if (airbnbLink != null) {
                applicationEventPublisher.publishEvent(ScrapeDataEvent(airbnbLink, it.id!!))
            }
        }

        return voteId
    }

    /**
     * Updates everything but the options, the community flag and the vacation dates.
     * The dates have their own endpoint, so that a caller that does not know them cannot erase them.
     */
    @Transactional
    fun updateVote(
        voteId: Long,
        req: CreateAirbnbVoteDto,
    ) {
        val currentUser = getCurrentUserOrThrow()
        val vote =
            voteDao.fetchOneById(voteId)
                ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Vote not found")

        if (vote.creatorId != currentUser.id) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Only the creator can update the vote")
        }

        vote.title = req.title
        vote.description = req.description
        vote.voteType = req.voteType
        vote.allowMulti = req.allowMultiVote
        vote.allowAnonymous = req.allowAnonymousVote
        vote.done = req.done

        voteDao.update(vote)
    }

    /**
     * Sets or clears the dates of the trip. They are information only and do not affect the state of the vote.
     */
    @Transactional
    fun updateVacationDates(
        voteId: Long,
        req: VacationDatesDto,
    ) {
        val currentUser = getCurrentUserOrThrow()
        val vote = getVoteOrThrow(voteId)

        if (vote.creatorId != currentUser.id) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Only the creator can change the vacation dates")
        }
        validateVacationDates(req.vacationStart, req.vacationEnd)

        vote.vacationStart = req.vacationStart
        vote.vacationEnd = req.vacationEnd
        voteDao.update(vote)
    }

    @Transactional
    fun deleteVote(voteId: Long) {
        val currentUser = getCurrentUserOrThrow()
        val vote =
            voteDao.fetchOneById(voteId)
                ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Vote not found")

        if (vote.creatorId != currentUser.id) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Only the creator can delete the vote")
        }

        voteDao.delete(vote)
    }

    @Transactional
    fun markVoteAsDone(
        voteId: Long,
        done: Boolean,
    ) {
        val currentUser = getCurrentUserOrThrow()
        val vote =
            voteDao.fetchOneById(voteId)
                ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Vote not found")

        if (vote.creatorId != currentUser.id) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "Only the creator can change vote status")
        }

        vote.done = done
        voteDao.update(vote)
    }

    @Transactional
    fun addVoteOption(
        voteId: Long,
        req: AirbnbVoteOptionDto,
    ): Long {
        val currentUser = getCurrentUserOrThrow()
        val vote = getVoteOrThrow(voteId)

        if (!voteCollaboratorService.canAddOption(vote, currentUser.id)) {
            throw ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "You are not allowed to add options to this vote",
            )
        }
        validateOption(req.label, req.airbnbLink)
        validateListingLink(req.airbnbLink)

        val option =
            VoteOptions(
                voteId = voteId,
                label = req.label,
                data =
                    JSONB.valueOf(
                        objectMapper.writeValueAsString(req.getAirbnbData()),
                    ),
                createdBy = currentUser.id,
            )

        voteOptionsDao.insert(option)

        applicationEventPublisher.publishEvent(ScrapeDataEvent(req.getAirbnbData().airbnbLink, option.id!!))
        return option.id ?: throw ResponseStatusException(
            HttpStatus.INTERNAL_SERVER_ERROR,
            "Failed to create option",
        )
    }

    @Transactional
    fun updateVoteOption(
        voteId: Long,
        optionId: Long,
        req: UpdateVoteOptionDto,
    ) {
        val currentUser = getCurrentUserOrThrow()
        val vote = getVoteOrThrow(voteId)
        val option = getOptionOrThrow(voteId, optionId)

        if (!voteCollaboratorService.canEditOption(vote, option, currentUser.id)) {
            throw ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "You are not allowed to update this option",
            )
        }

        val existingData =
            option.data?.data()?.let {
                objectMapper.readValue(it, AirbnbVoteOptionData::class.java)
            } ?: throw ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, "Option data is missing")

        val newLink = req.airbnbLink?.trim()?.takeIf { it != existingData.airbnbLink }
        validateOption(req.label, newLink ?: existingData.airbnbLink)
        // Only checked when changed, so that entries with an older link stay editable
        newLink?.let(::validateListingLink)

        val updatedData =
            AirbnbVoteOptionData(
                description = req.description,
                benefits = req.benefits,
                disadvantages = req.disadvantages,
                travelTime = req.travelTime,
                totalPrice = req.totalPrice,
                country = req.country,
                flightNeeded = req.flightNeeded,
                airbnbPrice = req.airbnbPrice,
                airbnbLink = newLink ?: existingData.airbnbLink,
            )

        // createdBy is never touched, so ownership stays with the original author
        option.label = req.label
        option.data = JSONB.valueOf(objectMapper.writeValueAsString(updatedData))

        voteOptionsDao.update(option)

        if (newLink != null && ListingSites.isSameListing(existingData.airbnbLink, newLink)) {
            // Only dates or tracking parameters changed: the scraped data still describes this listing
            dsl
                .update(VOTE_OPTION_EXTERNAL_DATA)
                .set(VOTE_OPTION_EXTERNAL_DATA.SOURCE_URL, newLink)
                .where(VOTE_OPTION_EXTERNAL_DATA.VOTE_OPTION_ID.eq(optionId))
                .execute()
            // A queued retry holds the old link. If one is still needed, the scheduler queues it with the new link
            scrapeRetryService.removeSuccessfulScrape(optionId)
        } else if (newLink != null) {
            // Link changed: drop the stale scraped data and scrape the new listing
            voteOptionExternalDataDao.delete(voteOptionExternalDataDao.fetchByVoteOptionId(optionId))
            locationService.clearScraped(optionId)
            scrapeRetryService.removeSuccessfulScrape(optionId)
            applicationEventPublisher.publishEvent(ScrapeDataEvent(newLink, optionId))
        }
    }

    @Transactional
    fun deleteVoteOption(
        voteId: Long,
        optionId: Long,
    ) {
        val currentUser = getCurrentUserOrThrow()
        val vote = getVoteOrThrow(voteId)
        val option = getOptionOrThrow(voteId, optionId)

        if (!voteCollaboratorService.canEditOption(vote, option, currentUser.id)) {
            throw ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "You are not allowed to delete this option",
            )
        }

        voteOptionsDao.delete(option)
    }

    /**
     * Scrapes the listing again. Existing data is only replaced if the scrape succeeds.
     * Not transactional: the scrape must not hold a database connection while it waits for the website.
     */
    fun rescrapeOption(
        voteId: Long,
        optionId: Long,
    ) {
        val currentUser = getCurrentUserOrThrow()
        val vote = getVoteOrThrow(voteId)
        val option = getOptionOrThrow(voteId, optionId)

        if (!voteCollaboratorService.canEditOption(vote, option, currentUser.id)) {
            throw ResponseStatusException(
                HttpStatus.FORBIDDEN,
                "You are not allowed to refresh this option",
            )
        }

        val link =
            option.getAirbnbLink()
                ?: throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Option has no link")

        if (!scrapeService.canScrape(link)) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Details cannot be fetched from this website")
        }

        val result = scrapeService.scrape(ScrapeDataEvent(link, optionId))
        if (result.postponedUntil != null) {
            throw ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE, result.error)
        }
        if (!result.success) {
            throw ResponseStatusException(HttpStatus.BAD_GATEWAY, result.error)
        }
        scrapeRetryService.removeSuccessfulScrape(optionId)
    }

    private fun getVoteOrThrow(voteId: Long): Votes =
        voteDao.fetchOneById(voteId)
            ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Vote not found")

    private fun getOptionOrThrow(
        voteId: Long,
        optionId: Long,
    ): VoteOptions {
        val option =
            voteOptionsDao.fetchOneById(optionId)
                ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Option not found")

        if (option.voteId != voteId) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Option does not belong to this vote")
        }
        return option
    }

    private fun validateOption(
        label: String,
        airbnbLink: String,
    ) {
        if (label.isBlank()) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Label is required")
        }
        val uri = runCatching { URI(airbnbLink.trim()) }.getOrNull()
        if (uri == null || uri.scheme !in setOf("http", "https") || uri.host.isNullOrBlank()) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid link")
        }
    }

    // Links to other websites are accepted, but links of the supported ones have to point to a listing
    private fun validateListingLink(link: String) {
        val site = ListingSites.of(link) ?: return
        if (site.toListingUrl(link) != null) return
        val message =
            when (site) {
                AirbnbUrl -> {
                    "This Airbnb link does not point to a listing (expected something like airbnb.com/rooms/123)"
                }

                NovasolUrl -> {
                    "This Novasol link does not point to a holiday home " +
                        "(expected something like novasol.com/holidayhome/cli137)"
                }

                else -> {
                    return
                }
            }
        throw ResponseStatusException(HttpStatus.BAD_REQUEST, message)
    }

    private fun validateVacationDates(
        start: LocalDate?,
        end: LocalDate?,
    ) {
        if ((start == null) != (end == null)) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Vacation dates need both a start and an end")
        }
        if (start != null && end != null && end <= start) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "The vacation has to end after it starts")
        }
    }

    private fun getCurrentUserOrThrow(): UserEntity {
        val authentication = SecurityContextHolder.getContext().authentication
        return if (authentication?.principal is UserEntity) {
            authentication.principal as UserEntity
        } else {
            throw ResponseStatusException(HttpStatus.UNAUTHORIZED, "User not authenticated")
        }
    }
}
