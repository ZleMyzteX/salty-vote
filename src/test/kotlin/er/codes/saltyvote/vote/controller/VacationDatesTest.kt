package er.codes.saltyvote.vote.controller

import com.jayway.jsonpath.JsonPath
import er.codes.saltyvote.jooq.tables.daos.VoteOptionAvailabilityDao
import er.codes.saltyvote.jooq.tables.pojos.VoteOptionAvailability
import er.codes.saltyvote.vote.VoteTestSupport
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.test.web.servlet.get
import org.springframework.test.web.servlet.post
import org.springframework.test.web.servlet.put
import java.time.LocalDate
import java.time.OffsetDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

class VacationDatesTest : VoteTestSupport() {
    @Autowired lateinit var availabilityDao: VoteOptionAvailabilityDao

    private val creator by lazy { user() }
    private val start = LocalDate.parse("2027-07-03")
    private val end = LocalDate.parse("2027-07-10")

    private fun dates(
        start: String?,
        end: String?,
    ) = listOfNotNull(start?.let { """"vacationStart":"$it"""" }, end?.let { """"vacationEnd":"$it"""" })
        .joinToString(",")

    private fun voteBody(dates: String = "") =
        """
        {"title":"Summer","description":"new","voteType":"RANKING","allowMultiVote":false,"allowAnonymousVote":false,
        "done":false,"options":[]${if (dates.isEmpty()) "" else ",$dates"}}
        """.trimIndent()

    private fun create(body: String) =
        mockMvc.post("/api/v1/votes/airbnb") {
            header("Remote-User", creator.username)
            contentType = MediaType.APPLICATION_JSON
            content = body
        }

    private fun put(
        path: String,
        body: String,
        username: String = creator.username,
    ) = mockMvc.put("/api/v1/votes/airbnb/$path") {
        header("Remote-User", username)
        contentType = MediaType.APPLICATION_JSON
        content = body
    }

    private fun enriched(voteId: Long?) =
        mockMvc.get("/api/v1/votes/airbnb/enriched/$voteId") { header("Remote-User", creator.username) }

    private fun storedDates(voteId: Long?): Pair<LocalDate?, LocalDate?> {
        val vote = votesDao.fetchOneById(voteId!!)!!
        return vote.vacationStart to vote.vacationEnd
    }

    @Test
    fun `a vote is created with vacation dates and shows them`() {
        val response =
            create(
                voteBody(dates("2027-07-03", "2027-07-10")),
            ).andExpect { status { isCreated() } }.andReturn()
        val voteId = JsonPath.read<Int>(response.response.contentAsString, "$.voteId").toLong()

        enriched(voteId).andExpect {
            jsonPath("$.vacationStart") { value("2027-07-03") }
            jsonPath("$.vacationEnd") { value("2027-07-10") }
        }
    }

    @Test
    fun `vacation dates are optional`() {
        val response = create(voteBody()).andExpect { status { isCreated() } }.andReturn()
        val voteId = JsonPath.read<Int>(response.response.contentAsString, "$.voteId").toLong()

        assertEquals(null to null, storedDates(voteId))
    }

    @Test
    fun `the creator sets and clears the dates`() {
        val vote = vote(creator)

        put("${vote.id}/vacation-dates", "{${dates("2027-07-03", "2027-07-10")}}").andExpect { status { isOk() } }
        assertEquals(start to end, storedDates(vote.id))

        put("${vote.id}/vacation-dates", """{"vacationStart":null,"vacationEnd":null}""")
            .andExpect { status { isOk() } }
        assertEquals(null to null, storedDates(vote.id))
    }

    @Test
    fun `incomplete or reversed dates are rejected`() {
        val vote = vote(creator)
        val invalid =
            listOf(
                dates("2027-07-03", null),
                dates(null, "2027-07-10"),
                dates("2027-07-10", "2027-07-03"),
                dates("2027-07-03", "2027-07-03"),
            )

        invalid.forEach { dates ->
            put("${vote.id}/vacation-dates", "{$dates}").andExpect { status { isBadRequest() } }
            create(voteBody(dates)).andExpect { status { isBadRequest() } }
        }
        assertEquals(null to null, storedDates(vote.id))
    }

    @Test
    fun `only the creator changes the dates`() {
        val vote = vote(creator)
        val body = "{${dates("2027-07-03", "2027-07-10")}}"

        put("${vote.id}/vacation-dates", body, username = user().username).andExpect { status { isForbidden() } }
        put("${Long.MAX_VALUE}/vacation-dates", body).andExpect { status { isNotFound() } }
        assertEquals(null to null, storedDates(vote.id))
    }

    @Test
    fun `updating the vote leaves the dates untouched`() {
        val vote = vote(creator)
        put("${vote.id}/vacation-dates", "{${dates("2027-07-03", "2027-07-10")}}").andExpect { status { isOk() } }

        // Without dates like the description editor, with others, and with ones that would be invalid
        listOf("", dates("2028-01-01", "2028-01-08"), dates("2028-01-01", null)).forEach { dates ->
            put("${vote.id}", voteBody(dates)).andExpect { status { isOk() } }
            assertEquals(start to end, storedDates(vote.id))
        }
        assertEquals("new", votesDao.fetchOneById(vote.id!!)!!.description)
    }

    @Test
    fun `vacation dates in the past change nothing about the vote`() {
        val vote = vote(creator)
        val link = "https://stub.invalid/listing/1"
        val option = option(vote, link)
        availabilityDao.insert(
            VoteOptionAvailability(
                voteOptionId = option.id,
                site = "stub",
                target = link,
                status = "LISTED",
                checkedAt = OffsetDateTime.now(),
                nextCheckAt = OffsetDateTime.now().plusDays(1),
            ),
        )

        put("${vote.id}/vacation-dates", "{${dates("2020-07-03", "2020-07-10")}}").andExpect { status { isOk() } }

        enriched(vote.id).andExpect {
            jsonPath("$.vacationStart") { value("2020-07-03") }
            jsonPath("$.done") { value(false) }
            jsonPath("$.canAddOptions") { value(true) }
            jsonPath("$.options[0].availability.status") { value("LISTED") }
        }
        mockMvc
            .post("/api/v1/votes/submissions") {
                header("Remote-User", user().username)
                contentType = MediaType.APPLICATION_JSON
                content = """{"voteId":${vote.id},"entries":[{"optionId":${option.id},"rank":1}]}"""
            }.andExpect { status { is2xxSuccessful() } }
    }
}
