package er.codes.saltyvote.availability

import er.codes.saltyvote.vote.VoteTestSupport
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.post
import kotlin.test.Test

class ListingCheckControllerTest : VoteTestSupport() {
    private fun check(username: String?) =
        mockMvc.post("/api/v1/listings/check") {
            username?.let { header("Remote-User", it) }
            contentType = MediaType.APPLICATION_JSON
            content = """{"link":"https://stub.invalid/listing/1?from=2099-07-03&to=2099-07-10"}"""
        }

    @Test
    fun `every logged-in user gets an answer`() {
        check(user().username).andExpect {
            status { isOk() }
            jsonPath("$.outcome") { value("NOT_NOW") }
            jsonPath("$.availability") { value(null) }
        }
    }

    @Test
    fun `without a login there is no answer`() {
        check(username = null).andExpect { status { isUnauthorized() } }
    }
}
