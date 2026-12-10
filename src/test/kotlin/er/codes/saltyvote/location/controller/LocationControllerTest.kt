package er.codes.saltyvote.location.controller

import er.codes.saltyvote.location.LocationTestSupport
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.delete
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.put
import kotlin.test.Test

@AutoConfigureMockMvc
class LocationControllerTest : LocationTestSupport() {
    @Autowired lateinit var mockMvc: MockMvc

    private val creator by lazy { user() }
    private val vote by lazy { vote(creator) }
    private val option by lazy { option(vote) }
    private val path by lazy { "/api/v1/votes/${vote.id}/options/${option.id}/location" }

    private val pin = """{"latitude":45.27,"longitude":14.27,"source":"MANUAL_PIN"}"""

    @Test
    fun `a user who cannot edit the option may read but not change its location`() {
        val other = user()

        mockMvc
            .put(path) {
                header("Remote-User", other.username)
                contentType = MediaType.APPLICATION_JSON
                content = pin
            }.andExpect { status { isForbidden() } }
        mockMvc.delete(path) { header("Remote-User", other.username) }.andExpect { status { isForbidden() } }
        mockMvc.get(path) { header("Remote-User", other.username) }.andExpect { status { isNotFound() } }
    }

    @Test
    fun `the creator sets the location and everyone sees it`() {
        mockMvc
            .put(path) {
                header("Remote-User", creator.username)
                contentType = MediaType.APPLICATION_JSON
                content = pin
            }.andExpect {
                status { isOk() }
                jsonPath("$.source") { value("MANUAL_PIN") }
            }

        mockMvc.get(path) { header("Remote-User", user().username) }.andExpect {
            status { isOk() }
            jsonPath("$.latitude") { value(45.27) }
        }
    }

    @Test
    fun `geocoding rejects too short queries`() {
        mockMvc.get("/api/v1/geocode?q=a") { header("Remote-User", creator.username) }.andExpect {
            status { isBadRequest() }
        }
    }

    @Test
    fun `geocoding returns matches`() {
        mockMvc.get("/api/v1/geocode?q=Medveja") { header("Remote-User", creator.username) }.andExpect {
            status { isOk() }
            jsonPath("$[0].city") { value("Medveja") }
        }
    }
}
