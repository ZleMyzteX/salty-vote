package er.codes.saltyvote.availability

import er.codes.saltyvote.vote.VoteTestSupport
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import kotlin.test.Test

class ListingCheckControllerTest : VoteTestSupport() {
    private val link = "https://stub.invalid/listing/1?from=2099-07-03&to=2099-07-10"

    private fun check(
        username: String?,
        link: String = this.link,
    ) = mockMvc.post("/api/v1/listings/check") {
        username?.let { header("Remote-User", it) }
        contentType = MediaType.APPLICATION_JSON
        content = """{"link":"$link"}"""
    }

    @Test
    fun `every logged-in user gets an answer, and the saved option shows it at once`() {
        check(user().username).andExpect {
            status { isOk() }
            jsonPath("$.outcome") { value("CHECKED") }
            jsonPath("$.availability.status") { value("FREE") }
            jsonPath("$.availability.checkedAt") { exists() }
        }

        val vote = vote(user())
        option(vote, link)
        mockMvc
            .get("/api/v1/votes/airbnb/enriched/${vote.id}") { header("Remote-User", user().username) }
            .andExpect { jsonPath("$.options[0].availability.status") { value("FREE") } }
    }

    @Test
    fun `a link without anything to check is a regular answer`() {
        check(user().username, "https://other.invalid/listing/1").andExpect {
            status { isOk() }
            jsonPath("$.outcome") { value("NOTHING_TO_CHECK") }
            jsonPath("$.availability") { value(null) }
        }
    }

    @Test
    fun `without a login there is no answer`() {
        check(username = null).andExpect { status { isUnauthorized() } }
    }
}
