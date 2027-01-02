package er.codes.saltyvote.availability.airbnb

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import com.fasterxml.jackson.databind.JsonNode
import com.fasterxml.jackson.databind.ObjectMapper
import er.codes.saltyvote.availability.AvailabilityProperties
import er.codes.saltyvote.availability.AvailabilityStatus
import er.codes.saltyvote.availability.AvailabilityStatus.BOOKED
import er.codes.saltyvote.availability.AvailabilityStatus.FREE
import er.codes.saltyvote.availability.AvailabilityStatus.GONE
import er.codes.saltyvote.availability.AvailabilityStatus.LISTED
import er.codes.saltyvote.availability.AvailabilityStatus.UNREACHABLE
import er.codes.saltyvote.availability.CheckResult
import er.codes.saltyvote.availability.airbnb.AirbnbCalendarFixture.aroundBooking
import er.codes.saltyvote.availability.airbnb.AirbnbCalendarFixture.freeDays
import er.codes.saltyvote.scrape.scrapers.ListingTestServer
import er.codes.saltyvote.scrape.scrapers.ListingTestServer.Companion.LISTING_PAGE
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertTimeout
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.slf4j.LoggerFactory
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import java.net.URLDecoder
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The check without the price query, which is switched off here. See [AirbnbPriceCheckTest] for both together. */
@ExtendWith(OutputCaptureExtension::class)
class AirbnbAvailabilityCheckerTest {
    private val server = ListingTestServer()
    private val today = LocalDate.parse("2027-01-15")
    private val properties =
        AvailabilityProperties().apply {
            airbnb.calendarOperationId = "op1"
            airbnb.priceOperationId = ""
            airbnb.apiKey = "key1"
        }
    private val calendarPath = "/api/v3/StaysPdpAtomicAvailabilityCalendarV2Query/op1"
    private val checker = checker()

    private val room = "https://www.airbnb.com/rooms/123"
    private val share = "https://www.airbnb.co.uk/l/AbC"
    private val freeStay = "check_in=2027-05-15&check_out=2027-05-18"

    @AfterEach
    fun stopServer() = server.close()

    private fun checker(timeout: Duration = Duration.ofSeconds(5)): AirbnbAvailabilityChecker {
        val pageClient = server.client(timeout)
        val clock = Clock.fixed(today.atTime(12, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC)
        return AirbnbAvailabilityChecker(
            pageClient,
            AirbnbPriceClient(pageClient, properties),
            AirbnbCalendarClient(pageClient, properties),
            clock,
        )
    }

    private fun status(target: String): AvailabilityStatus = (checker.check(target) as CheckResult.Checked).status

    private fun paths() = server.requests.map { it.uri.path }

    private fun calendar(days: List<AirbnbCalendarDay> = aroundBooking) =
        server.on(calendarPath, body = AirbnbCalendarFixture.json(days))

    private fun permissionDenied() =
        server.on(
            calendarPath,
            body = """{"data":{"node":null},"errors":[{"extensions":{"errorType":"PERMISSION_DENIED"}}]}""",
        )

    private fun outdatedOperation() =
        server.on(calendarPath, status = 400, body = """{"error_code":400,"error_type":"persisted_query_not_found"}""")

    private fun redirect(
        path: String,
        location: String,
    ) = server.on(path, status = 302, headers = mapOf("Location" to location))

    // targetOf

    @Test
    fun `only targets with valid dates have dates`() {
        val withDates = listOf("$room?$freeStay", "$share?$freeStay&adults=2")
        val without = listOf(room, share, "$room?check_in=2027-05-18&check_out=2027-05-15")

        withDates.forEach { assertEquals(true, checker.hasDates(checker.targetOf(it, today)!!), it) }
        without.forEach { assertEquals(false, checker.hasDates(checker.targetOf(it, today)!!), it) }
    }

    @Test
    fun `links with the same meaning have the same target`() {
        val dates = "check_in=2027-07-03&check_out=2027-07-10"

        listOf(
            "$room?$dates",
            "https://airbnb.com.au/rooms/plus/123?$dates&adults=0&children=0",
            // Without an adult, the link does not say who travels
            "$room?$dates&children=2&pets=1&guests=4",
        ).forEach { assertEquals("$room?$dates", checker.targetOf(it, today), it) }

        listOf(
            "$room?$dates&adults=4&children=2",
            "https://www.airbnb.de/rooms/123/?s=76&check_out=2027-07-10&children=2&adults=4&check_in=2027-07-03#photos",
            "$room?$dates&adults=4&children=2&infants=0&pets=&guests=9",
        ).forEach { assertEquals("$room?$dates&adults=4&children=2", checker.targetOf(it, today), it) }
    }

    @Test
    fun `targets name all guests in a fixed order and keep their meaning`() {
        val expected = "$room?$freeStay&adults=2&children=1&infants=3&pets=4"

        assertEquals(expected, checker.targetOf("$room?pets=4&infants=3&children=1&adults=2&$freeStay", today))
        assertEquals(expected, checker.targetOf(expected, today))
        assertEquals("$share?$freeStay&adults=2", checker.targetOf("$share?adults=2&$freeStay", today))
    }

    @Test
    fun `links without valid dates have the bare listing as target`() {
        assertEquals(room, checker.targetOf("https://www.airbnb.de/rooms/123?s=76", today))
        assertEquals(room, checker.targetOf("$room?check_in=2027-07-03", today))
        assertEquals(room, checker.targetOf("$room?adults=4&children=2", today))
        assertEquals(room, checker.targetOf("$room?check_in=2027-07-10&check_out=2027-07-03", today))
    }

    @Test
    fun `share links keep their own url and valid dates`() {
        assertEquals(share, checker.targetOf("$share?s=76", today))
        assertEquals("$share?$freeStay", checker.targetOf("$share?s=76&$freeStay", today))
    }

    @Test
    fun `there is nothing to check for past dates and other links`() {
        assertNull(checker.targetOf("$room?check_in=2027-01-14&check_out=2027-01-20", today))
        assertNull(checker.targetOf("$share?check_in=2027-01-14&check_out=2027-01-20", today))
        assertEquals(
            "$room?check_in=2027-01-15&check_out=2027-01-20",
            checker.targetOf("$room?check_in=2027-01-15&check_out=2027-01-20", today),
        )
        listOf(
            "https://www.airbnb.com/wishlists/1",
            "https://airbnb.evil.com/rooms/123",
            "https://www.booking.com/hotel/1",
            "https://www.airbnb.com/rooms/123?a=%zz",
            "",
        ).forEach { assertNull(checker.targetOf(it, today), it) }
        assertTrue(server.requests.isEmpty())
    }

    // Links with dates

    @ParameterizedTest
    @CsvSource(
        "2027-05-15, 2027-05-18, FREE",
        "2027-05-15, 2027-05-19, BOOKED",
        "2027-05-16, 2027-05-18, NOT_BOOKABLE",
        "2027-05-18, 2027-05-25, UNREACHABLE",
    )
    fun `dated room links are answered by the calendar alone`(
        checkIn: String,
        checkOut: String,
        expected: AvailabilityStatus,
    ) {
        calendar()

        assertEquals(expected, status("$room?check_in=$checkIn&check_out=$checkOut"))
        assertEquals(listOf(calendarPath), paths())
    }

    @ParameterizedTest
    @CsvSource(
        "2027-07-03, 2027-07-10, 7, 2027, 1",
        "2027-07-28, 2027-08-01, 7, 2027, 2",
        "2027-12-28, 2028-01-04, 12, 2027, 2",
    )
    fun `the query asks for the months of the stay`(
        checkIn: String,
        checkOut: String,
        month: Int,
        year: Int,
        count: Int,
    ) {
        calendar(freeDays(checkIn, checkOut))

        assertEquals(FREE, status("$room?check_in=$checkIn&check_out=$checkOut"))

        val request = server.requests.single()
        val query =
            request.uri.rawQuery.split('&').associate {
                it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8)
            }
        val variables = json(query.getValue("variables"))
        assertEquals(setOf("operationName", "locale", "currency", "variables", "extensions"), query.keys)
        assertEquals("StaysPdpAtomicAvailabilityCalendarV2Query", query["operationName"])
        assertEquals("en", query["locale"])
        assertEquals("EUR", query["currency"])
        assertEquals("DemandStayListing:123", String(Base64.getDecoder().decode(variables["listingId"].asText())))
        assertEquals(
            json("""{"month":$month,"year":$year,"count":$count,"returnPropertyLevelCalendarIfApplicable":false}"""),
            variables["input"],
        )
        assertEquals(
            json("""{"persistedQuery":{"version":1,"sha256Hash":"op1"}}"""),
            json(query.getValue("extensions")),
        )
        assertEquals("key1", request.headers["x-airbnb-api-key"])
        assertEquals("en", request.headers["accept-language"])
        assertTrue(request.headers.getValue("user-agent").startsWith("Mozilla/5.0"))
    }

    private fun json(text: String): JsonNode = ObjectMapper().readTree(text)

    @Test
    fun `dates that the calendar cannot answer cause no request`() {
        assertEquals(UNREACHABLE, status("$room?check_in=2027-01-14&check_out=2027-01-20"))
        assertEquals(UNREACHABLE, status("$room?check_in=2027-05-15&check_out=2927-05-18"))
        assertTrue(server.requests.isEmpty())
    }

    // Links without dates

    @Test
    fun `undated links are listed if the page has listing data`() {
        server.on("/rooms/123", body = LISTING_PAGE)

        assertEquals(LISTED, status(room))
        assertEquals(listOf("/rooms/123"), paths())
    }

    @ParameterizedTest
    @CsvSource("404, GONE", "410, GONE", "200, UNREACHABLE", "500, UNREACHABLE", "401, UNREACHABLE")
    fun `undated links without listing data depend on the status`(
        httpStatus: Int,
        expected: AvailabilityStatus,
    ) {
        server.on("/rooms/123", status = httpStatus, body = "<title>Oops</title>")

        assertEquals(expected, status(room))
        assertEquals(1, server.requests.size)
    }

    @Test
    fun `listing data on an error page does not count`() {
        server.on("/rooms/123", status = 500, body = LISTING_PAGE)

        assertEquals(UNREACHABLE, status(room))
    }

    // Share links

    @Test
    fun `dated share links take the room from the final url and keep their own dates`() {
        redirect("/l/AbC", "/rooms/123?check_in=2027-05-18&check_out=2027-05-20")
        server.on("/rooms/123", body = "<html></html>")
        calendar()

        assertEquals(FREE, status("$share?$freeStay"))
        assertEquals(listOf("/l/AbC", "/rooms/123", calendarPath), paths())
        assertNull(
            server.requests
                .first()
                .uri.query,
        )
    }

    @Test
    fun `share links without dates take them from the final url`() {
        redirect("/l/AbC", "/rooms/123?s=76&check_in=2027-05-15&check_out=2027-05-19")
        server.on("/rooms/123", body = LISTING_PAGE)
        calendar()

        assertEquals(BOOKED, status(share))
    }

    @ParameterizedTest
    @ValueSource(strings = ["", "?check_in=2027-01-14&check_out=2027-01-20"])
    fun `share links that reveal no future dates are checked for existence with one fetch`(query: String) {
        redirect("/l/AbC", "/rooms/123$query")
        server.on("/rooms/123", body = LISTING_PAGE)

        assertEquals(LISTED, status(share))
        assertEquals(listOf("/l/AbC", "/rooms/123"), paths())
    }

    @Test
    fun `share links to a removed listing are gone`() {
        redirect("/l/AbC", "/rooms/123")
        server.on("/rooms/123", status = 410)

        assertEquals(GONE, status(share))
        assertEquals(GONE, status("$share?$freeStay"))
    }

    @Test
    fun `custom links without redirect are listed, but reveal no room for the calendar`() {
        server.on("/h/my-house", body = LISTING_PAGE)

        assertEquals(LISTED, status("https://www.airbnb.com/h/my-house"))
        assertEquals(UNREACHABLE, status("https://www.airbnb.com/h/my-house?$freeStay"))
        assertEquals(listOf("/h/my-house", "/h/my-house"), paths())
    }

    @ParameterizedTest
    @ValueSource(ints = [200, 410, 429])
    fun `share links to another website are unreachable whatever it answers`(httpStatus: Int) {
        // The same server, but under a name that is not mapped to airbnb.com
        redirect("/l/AbC", "http://localhost:${server.port}/rooms/123?$freeStay")
        server.on("/rooms/123", status = httpStatus, body = LISTING_PAGE)
        calendar()

        assertEquals(UNREACHABLE, status(share))
        assertEquals(UNREACHABLE, status("$share?$freeStay"))
        assertTrue(calendarPath !in paths())
    }

    // Permission denied

    @ParameterizedTest
    @CsvSource("404, GONE", "410, GONE", "200, UNREACHABLE", "500, UNREACHABLE")
    fun `a denied calendar is confirmed with the page`(
        httpStatus: Int,
        expected: AvailabilityStatus,
    ) {
        permissionDenied()
        server.on("/rooms/123", status = httpStatus, body = LISTING_PAGE)

        assertEquals(expected, status("$room?$freeStay"))
        assertEquals(listOf(calendarPath, "/rooms/123"), paths())
    }

    @Test
    fun `a denied calendar behind a share link needs no third request`() {
        redirect("/l/AbC", "/rooms/123")
        server.on("/rooms/123", body = LISTING_PAGE)
        permissionDenied()

        assertEquals(UNREACHABLE, status("$share?$freeStay"))
        assertEquals(listOf("/l/AbC", "/rooms/123", calendarPath), paths())
    }

    // Outdated operation id

    @Test
    fun `an outdated operation id stops all calendar queries and is reported once`() {
        val logger = LoggerFactory.getLogger(AirbnbCalendarClient::class.java) as Logger
        val log = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(log)
        outdatedOperation()
        server.on("/rooms/123", body = LISTING_PAGE)

        repeat(3) { assertEquals(UNREACHABLE, status("$room?$freeStay")) }

        assertEquals(listOf(calendarPath), paths())
        logger.detachAppender(log)
        val event = log.list.single()
        assertEquals(Level.ERROR, event.level)
        assertTrue("availability.airbnb.calendar-operation-id" in event.formattedMessage)
        assertEquals(LISTED, status(room))
    }

    // Blocks

    @ParameterizedTest
    @ValueSource(ints = [202, 403, 429, 503])
    fun `refused requests block the site`(httpStatus: Int) {
        // Not HTML, as from a bot protection
        val headers = mapOf("Retry-After" to "3600", "Content-Type" to "application/json")
        val expected = CheckResult.Blocked("status $httpStatus", Duration.ofHours(1))
        server.on(calendarPath, status = httpStatus, body = "{}", headers = headers)
        server.on("/rooms/123", status = httpStatus, body = "{}", headers = headers)
        server.on("/l/AbC", status = httpStatus, body = "{}", headers = headers)

        assertEquals(expected, checker.check("$room?$freeStay"))
        assertEquals(expected, checker.check(room))
        assertEquals(expected, checker.check("$share?$freeStay"))
        assertEquals(3, server.requests.size)
    }

    @Test
    fun `a block while confirming a denied calendar counts too`() {
        permissionDenied()
        server.on("/rooms/123", status = 403)

        assertEquals(CheckResult.Blocked("status 403", null), checker.check("$room?$freeStay"))
    }

    @Test
    fun `a block counts even if its body never arrives`() {
        server.stallBody("/rooms/123", 429)
        server.stallBody(calendarPath, 429)
        val checker = checker(Duration.ofMillis(500))

        assertEquals(CheckResult.Blocked("status 429", null), checker.check(room))
        assertEquals(CheckResult.Blocked("status 429", null), checker.check("$room?$freeStay"))
    }

    @Test
    fun `a stalled body ends with the timeout`() {
        server.stallBody("/rooms/123", 200)

        assertTimeout(Duration.ofSeconds(5)) {
            val result = checker(Duration.ofMillis(500)).check(room)
            assertEquals(UNREACHABLE, (result as CheckResult.Checked).status)
        }
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "120                           | PT2M",
            "Fri, 15 Jan 2027 14:00:00 GMT | PT2H",
            "Fri, 15 Jan 2027 11:00:00 GMT |",
            "0                             |",
            "-5                            |",
            "99999999999999999999          |",
            "soon                          |",
        ],
    )
    fun `the requested pause is seconds or a date`(
        header: String,
        expected: Duration?,
    ) {
        server.on("/rooms/123", status = 429, headers = mapOf("Retry-After" to header))

        assertEquals(CheckResult.Blocked("status 429", expected), checker.check(room))
    }

    // Everything else

    @ParameterizedTest
    @ValueSource(
        strings = [
            "",
            "<html>captcha</html>",
            "[]",
            "null",
            "{}",
            """{"data":{"node":{"pdpAvailabilityCalendar":null}}}""",
            """{"data":{"node":{"pdpAvailabilityCalendar":{"calendarMonths":[]}}}}""",
            """{"data":{"node":{"pdpAvailabilityCalendar":{"calendarMonths":[{"days":[{"calendarDate":"x"}]}]}}}}""",
            """{"errors":[{"extensions":{"errorType":"INTERNAL"}}]}""",
        ],
    )
    fun `unexpected calendar answers are unreachable`(body: String) {
        server.on(calendarPath, body = body)

        assertEquals(UNREACHABLE, status("$room?$freeStay"))
        assertEquals(1, server.requests.size)
    }

    @Test
    fun `other calendar errors are logged with their status`(output: CapturedOutput) {
        server.on(calendarPath, status = 500, body = "{}")

        assertEquals(UNREACHABLE, status("$room?$freeStay"))
        assertTrue("status 500" in output.all)
        assertEquals(1, server.requests.size)
    }

    @Test
    fun `timeouts are unreachable and not repeated`() {
        server.hang("/rooms/123")
        server.hang(calendarPath)
        val checker = checker(Duration.ofMillis(500))

        listOf(room, "$room?$freeStay").forEach {
            assertEquals(UNREACHABLE, (checker.check(it) as CheckResult.Checked).status)
        }
        assertEquals(listOf("/rooms/123", calendarPath), paths())
    }

    @Test
    fun `an unreachable server or a broken target does not throw`() {
        server.close()

        listOf(room, "$room?$freeStay", share, "", "not a url", "https://www.airbnb.com/wishlists/1").forEach {
            assertEquals(UNREACHABLE, status(it), it)
        }
    }
}
