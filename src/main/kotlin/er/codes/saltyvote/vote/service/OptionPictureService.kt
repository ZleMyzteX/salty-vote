package er.codes.saltyvote.vote.service

import er.codes.saltyvote.jooq.tables.daos.VoteOptionPictureDao
import er.codes.saltyvote.jooq.tables.daos.VoteOptionsDao
import er.codes.saltyvote.jooq.tables.daos.VotesDao
import er.codes.saltyvote.jooq.tables.pojos.VoteOptionPicture
import er.codes.saltyvote.jooq.tables.references.VOTE_OPTION_PICTURE
import org.jooq.DSLContext
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.server.ResponseStatusException
import java.time.OffsetDateTime
import java.util.UUID

/**
 * Cover pictures that users upload for an option. They take the place of the fetched picture, and survive a change of
 * the link and a new scrape.
 */
@Service
class OptionPictureService(
    private val dsl: DSLContext,
    private val pictureDao: VoteOptionPictureDao,
    private val votesDao: VotesDao,
    private val voteOptionsDao: VoteOptionsDao,
    private val voteCollaboratorService: VoteCollaboratorService,
) {
    fun find(optionId: Long): VoteOptionPicture? = pictureDao.fetchOneByVoteOptionId(optionId)

    /** The time of each option's upload in milliseconds, without loading the pictures. Options without one are missing */
    fun versionsOf(optionIds: Collection<Long>): Map<Long, Long> =
        dsl
            .select(VOTE_OPTION_PICTURE.VOTE_OPTION_ID, VOTE_OPTION_PICTURE.UPDATED_AT)
            .from(VOTE_OPTION_PICTURE)
            .where(VOTE_OPTION_PICTURE.VOTE_OPTION_ID.`in`(optionIds))
            .fetch()
            .associate { it.value1()!! to it.value2()!!.toInstant().toEpochMilli() }

    fun save(
        voteId: Long,
        optionId: Long,
        content: ByteArray,
        userId: UUID,
    ) {
        requireEditRights(voteId, optionId, userId)
        // What the browser claims is not reliable, and the picture is served with this type
        val type =
            pictureType(content)
                ?: throw ResponseStatusException(
                    HttpStatus.BAD_REQUEST,
                    "Only JPEG, PNG and WebP pictures are supported",
                )
        val now = OffsetDateTime.now()

        dsl
            .insertInto(VOTE_OPTION_PICTURE)
            .set(VOTE_OPTION_PICTURE.VOTE_OPTION_ID, optionId)
            .set(VOTE_OPTION_PICTURE.CONTENT, content)
            .set(VOTE_OPTION_PICTURE.CONTENT_TYPE, type)
            .set(VOTE_OPTION_PICTURE.UPDATED_AT, now)
            .onConflict(VOTE_OPTION_PICTURE.VOTE_OPTION_ID)
            .doUpdate()
            .set(VOTE_OPTION_PICTURE.CONTENT, content)
            .set(VOTE_OPTION_PICTURE.CONTENT_TYPE, type)
            .set(VOTE_OPTION_PICTURE.UPDATED_AT, now)
            .execute()
    }

    /** Does nothing if there is no uploaded picture */
    fun delete(
        voteId: Long,
        optionId: Long,
        userId: UUID,
    ) {
        requireEditRights(voteId, optionId, userId)
        pictureDao.deleteById(optionId)
    }

    private fun pictureType(content: ByteArray): String? {
        // One byte per character, so that the signatures can be compared as text
        val start = String(content, 0, minOf(content.size, 12), Charsets.ISO_8859_1)
        return when {
            start.startsWith("\u00FF\u00D8\u00FF") -> "image/jpeg"
            start.startsWith("\u0089PNG\r\n\u001A\n") -> "image/png"
            start.startsWith("RIFF") && start.endsWith("WEBP") -> "image/webp"
            else -> null
        }
    }

    private fun requireEditRights(
        voteId: Long,
        optionId: Long,
        userId: UUID,
    ) {
        val vote =
            votesDao.fetchOneById(voteId) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Vote not found")
        val option =
            voteOptionsDao.fetchOneById(optionId)
                ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "Option not found")
        if (option.voteId != voteId) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "Option does not belong to this vote")
        }
        if (!voteCollaboratorService.canEditOption(vote, option, userId)) {
            throw ResponseStatusException(HttpStatus.FORBIDDEN, "You are not allowed to change this option's picture")
        }
    }
}
