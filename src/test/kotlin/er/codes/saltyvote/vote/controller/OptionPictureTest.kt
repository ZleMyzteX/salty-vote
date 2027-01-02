package er.codes.saltyvote.vote.controller

import er.codes.saltyvote.jooq.tables.daos.LocalPictureStoreDao
import er.codes.saltyvote.jooq.tables.daos.VoteOptionExternalDataDao
import er.codes.saltyvote.jooq.tables.daos.VoteOptionPictureDao
import er.codes.saltyvote.jooq.tables.pojos.LocalPictureStore
import er.codes.saltyvote.jooq.tables.pojos.VoteOptionExternalData
import er.codes.saltyvote.vote.VoteTestSupport
import org.hamcrest.Matchers.nullValue
import org.jooq.JSONB
import org.junit.jupiter.api.io.TempDir
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.mock.web.MockMultipartFile
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.multipart
import org.springframework.test.web.servlet.put
import java.nio.file.Path
import kotlin.io.path.writeBytes
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class OptionPictureTest : VoteTestSupport() {
    @Autowired lateinit var pictureDao: VoteOptionPictureDao

    @Autowired lateinit var externalDataDao: VoteOptionExternalDataDao

    @Autowired lateinit var pictureStoreDao: LocalPictureStoreDao

    private val creator by lazy { user() }
    private val vote by lazy { vote(creator) }
    private val option by lazy { option(vote, "https://www.booking.com/hotel/at/sacher-wien.html") }

    private val jpeg = bytes(0xFF, 0xD8, 0xFF, 0xE0) + "jpeg".toByteArray()
    private val png = bytes(0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A) + "png".toByteArray()
    private val webp = "RIFF1234WEBPVP8 ".toByteArray()

    private fun bytes(vararg values: Int) = ByteArray(values.size) { values[it].toByte() }

    private fun upload(
        content: ByteArray,
        username: String = creator.username,
        voteId: Long = vote.id!!,
    ) = mockMvc.multipart("/api/v1/votes/$voteId/options/${option.id}/picture") {
        // The claimed type is always the same: only the content counts
        file(MockMultipartFile("file", "cover", "image/gif", content))
        header("Remote-User", username)
    }

    private fun remove(username: String = creator.username) =
        mockMvc.delete("/api/v1/votes/${vote.id}/options/${option.id}/picture") { header("Remote-User", username) }

    private fun picture() =
        mockMvc.get("/api/v1/votes/airbnb/enriched/options/${option.id}/picture") {
            header("Remote-User", creator.username)
        }

    private fun enrichedVote() =
        mockMvc.get("/api/v1/votes/airbnb/enriched/${vote.id}") { header("Remote-User", creator.username) }

    private fun fetchedPicture(
        directory: Path,
        content: ByteArray,
    ) {
        val file = directory.resolve("fetched.png").also { it.writeBytes(content) }
        val stored = LocalPictureStore(localPath = file.toString()).also(pictureStoreDao::insert)
        externalDataDao.insert(
            VoteOptionExternalData(
                voteOptionId = option.id,
                sourceUrl = "https://www.airbnb.com/rooms/1",
                airbnbTitle = "Villa",
                airbnbReviewCount = 0.toBigDecimal(),
                airbnbStarRating = 0.toBigDecimal(),
                airbnbPictureUrl = "https://example.com/1.png",
                airbnbPictureLocalId = stored.id,
                rawPayload = JSONB.valueOf("{}"),
            ),
        )
    }

    @Test
    fun `each supported format is stored and served with its real type`() {
        mapOf(jpeg to "image/jpeg", png to "image/png", webp to "image/webp").forEach { (content, type) ->
            upload(content).andExpect { status { isNoContent() } }

            picture().andExpect {
                status { isOk() }
                content {
                    contentType(type)
                    bytes(content)
                }
            }
        }
    }

    @Test
    fun `other files are refused and the previous picture stays`() {
        upload(jpeg)

        listOf("<svg onload='alert(1)'/>".toByteArray(), "GIF89a".toByteArray(), ByteArray(0)).forEach {
            upload(it).andExpect { status { isBadRequest() } }
        }

        assertContentEquals(jpeg, pictureDao.fetchOneByVoteOptionId(option.id!!)?.content)
    }

    @Test
    fun `the vote tells which version is uploaded`() {
        // Created on first use
        assertNotNull(option.id)
        enrichedVote().andExpect { jsonPath("$.options[0].uploadedPictureVersion") { value(nullValue()) } }

        upload(jpeg)
        val first =
            pictureDao
                .fetchOneByVoteOptionId(option.id!!)!!
                .updatedAt!!
                .toInstant()
                .toEpochMilli()
        enrichedVote().andExpect { jsonPath("$.options[0].uploadedPictureVersion") { value(first) } }

        Thread.sleep(2)
        upload(png)
        assertNotEquals(
            first,
            pictureDao
                .fetchOneByVoteOptionId(option.id!!)!!
                .updatedAt!!
                .toInstant()
                .toEpochMilli(),
        )
    }

    @Test
    fun `an upload hides the fetched picture until it is removed`(
        @TempDir directory: Path,
    ) {
        fetchedPicture(directory, png)
        upload(jpeg)
        picture().andExpect { content { bytes(jpeg) } }

        remove().andExpect { status { isNoContent() } }

        picture().andExpect { content { bytes(png) } }
    }

    @Test
    fun `it survives a change to another listing`() {
        upload(jpeg)

        mockMvc
            .put("/api/v1/votes/airbnb/${vote.id}/options/${option.id}") {
                header("Remote-User", creator.username)
                contentType = MediaType.APPLICATION_JSON
                content = """{"label":"Other",${optionFields("https://www.airbnb.com/rooms/2")}}"""
            }.andExpect { status { isOk() } }

        assertNotNull(pictureDao.fetchOneByVoteOptionId(option.id!!))
    }

    @Test
    fun `it is deleted with its option`() {
        upload(jpeg)

        voteOptionsDao.deleteById(option.id!!)

        assertNull(pictureDao.fetchOneByVoteOptionId(option.id!!))
    }

    @Test
    fun `only those who may edit the option can change its picture`() {
        val stranger = user().username

        upload(jpeg, stranger).andExpect { status { isForbidden() } }
        assertNull(pictureDao.fetchOneByVoteOptionId(option.id!!))

        upload(jpeg)
        remove(stranger).andExpect { status { isForbidden() } }
        assertNotNull(pictureDao.fetchOneByVoteOptionId(option.id!!))
    }

    @Test
    fun `the option has to belong to the vote`() {
        upload(jpeg, voteId = vote(creator).id!!).andExpect { status { isBadRequest() } }
        upload(jpeg, voteId = -1).andExpect { status { isNotFound() } }
    }

    @Test
    fun `removing nothing is fine`() {
        remove().andExpect { status { isNoContent() } }
    }
}
