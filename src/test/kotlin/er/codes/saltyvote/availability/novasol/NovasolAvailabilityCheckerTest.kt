package er.codes.saltyvote.availability.novasol

import er.codes.saltyvote.availability.AvailabilityStatus
import er.codes.saltyvote.availability.AvailabilityStatus.BOOKED
import er.codes.saltyvote.availability.AvailabilityStatus.FREE
import er.codes.saltyvote.availability.AvailabilityStatus.GONE
import er.codes.saltyvote.availability.AvailabilityStatus.LISTED
import er.codes.saltyvote.availability.AvailabilityStatus.NOT_BOOKABLE
import er.codes.saltyvote.availability.AvailabilityStatus.UNREACHABLE
import er.codes.saltyvote.availability.CheckResult
import er.codes.saltyvote.availability.StayPrice
import er.codes.saltyvote.scrape.scrapers.ListingTestServer
import er.codes.saltyvote.scrape.scrapers.NovasolFixtures
import er.codes.saltyvote.scrape.scrapers.NovasolFixtures.saleability
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import java.math.BigDecimal
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneOffset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NovasolAvailabilityCheckerTest {
    private val server = ListingTestServer()
    private val today = LocalDate.parse("2027-01-15")
    private val checker = checker()

    private val house = "https://www.novasol.com/holidayhome/cli137"
    private val stay = "$house?start=03-07-2027&nights=7&adult=2"
    private val taken = "$house?start=10-03-2027&nights=5&adult=2"

    private val pagePath = "/holidayhome/cli137"
    private val saleabilityPath = "/api/pdp/saleability"
    private val calendarPath = "/api/pdp/search/calendar/start-date"

    @AfterEach
    fun stopServer() = server.close()

    private fun checker(timeout: Duration = Duration.ofSeconds(5)): NovasolAvailabilityChecker {
        val pageClient = server.client(timeout)
        val clock = Clock.fixed(today.atTime(12, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC)
        return NovasolAvailabilityChecker(pageClient, NovasolClient(pageClient), clock)
    }

    private fun checked(target: String) = checker.check(target) as CheckResult.Checked

    private fun status(target: String): AvailabilityStatus = checked(target).status

    private fun paths() = server.requests.map { it.uri.path }

    private fun saleable(body: String) = server.on(saleabilityPath, body = body)

    private fun calendar(body: String = NovasolFixtures.calendar(NovasolFixtures.aroundBooking)) =
        server.on(calendarPath, body = body)

    // targetOf

    @Test
    fun `links to the same house and stay share a target`() {
        val expected = "$house?start=03-07-2027&nights=7&adult=2&child=1&pets=1"

        listOf(
            expected,
            "https://www.novasol.dk/p/CLI137?pets=1&children=1&nights=7&adults=2&start=03-07-2027&infant=1",
            "https://www.novasol.at/ferienhaus/x-cli137?start=03-07-2027&nights=7&child=1&pets=1",
        ).forEach { assertEquals(expected, checker.targetOf(it, today), it) }
    }

    @Test
    fun `without guests the target names the two adults the page assumes`() {
        assertEquals(stay, checker.targetOf("$house?start=03-07-2027&nights=7&child=0", today))
    }

    @Test
    fun `without dates the target is the bare house`() {
        listOf(house, "$house?adult=4", "$house?start=2027-07-03&nights=7", "$house?start=31-02-2027&nights=7")
            .forEach {
                assertEquals(house, checker.targetOf(it, today), it)
                assertEquals(false, checker.hasDates(house))
            }
        assertTrue(checker.hasDates(stay))
    }

    @Test
    fun `there is nothing to check for past dates and other links`() {
        assertNull(checker.targetOf("$house?start=14-01-2027&nights=7", today))
        assertNull(checker.targetOf("https://www.novasol.com/holidayhome/croatia", today))
        assertNull(checker.targetOf("https://novasol.evil.com/holidayhome/cli137", today))
        assertTrue(server.requests.isEmpty())
    }

    // Links without dates

    @ParameterizedTest
    @CsvSource("404, GONE", "410, GONE", "500, UNREACHABLE")
    fun `the status of the page tells whether a house is gone`(
        httpStatus: Int,
        expected: AvailabilityStatus,
    ) {
        server.on(pagePath, httpStatus, NovasolFixtures.MISSING_PAGE)

        assertEquals(expected, status(house))
        assertEquals(listOf(pagePath), paths())
    }

    @Test
    fun `a page is only listed with the house's metadata`() {
        server.on(pagePath, body = NovasolFixtures.HOUSE_PAGE)
        server.on("/holidayhome/cli138", body = NovasolFixtures.MISSING_PAGE)

        assertEquals(LISTED, status(house))
        assertEquals(UNREACHABLE, status("https://www.novasol.com/holidayhome/cli138"))
        assertEquals(2, server.requests.size)
    }

    // Links with dates

    @Test
    fun `a saleable stay is free with its price and needs one request`() {
        saleable(saleability(true))

        val result = checked("$house?start=03-07-2027&nights=7&adult=2&child=1&pets=1")

        assertEquals(FREE, result.status)
        assertEquals(StayPrice(BigDecimal("6034"), guests = 3, nights = 7), result.price)
        val request = server.requests.single()
        assertEquals(
            "$saleabilityPath?propertyCode=CLI137&date=2027-07-03&lengthOfStay=7&salesMarket=999" +
                "&adults=2&children=1&pets=1",
            request.uri.toString(),
        )
        assertEquals("application/json", request.headers["accept"])
    }

    @ParameterizedTest
    @CsvSource("DKK, 45014", "EUR, 0", "EUR, -5", "EUR, \"6034\"", "EUR,")
    fun `without a positive price in euros a free stay has none`(
        currency: String,
        price: String?,
    ) {
        saleable(saleability(true, price, currency))

        val result = checked(stay)

        assertEquals(FREE, result.status)
        assertNull(result.price)
        assertEquals(1, server.requests.size)
    }

    @ParameterizedTest
    @CsvSource(
        "10-03-2027, 5, BOOKED",
        "05-07-2027, 7, NOT_BOOKABLE",
        "03-07-2027, 4, NOT_BOOKABLE",
        "08-03-2027, 4, BOOKED",
        "01-03-2028, 7, UNREACHABLE",
    )
    fun `an unsaleable stay is explained by the calendar and never has a price`(
        start: String,
        nights: Int,
        expected: AvailabilityStatus,
    ) {
        saleable(saleability(false, price = "1784"))
        calendar()

        val result = checked("$house?start=$start&nights=$nights&adult=3&child=1")

        assertEquals(expected, result.status)
        assertNull(result.price)
        assertEquals(listOf(saleabilityPath, calendarPath), paths())
        assertEquals(
            "propertyCode=CLI137&adults=3&salesMarket=999&brand=novasol",
            server.requests
                .last()
                .uri.rawQuery,
        )
    }

    @Test
    fun `a rejected saleability query is left to the calendar`() {
        server.on(saleabilityPath, 400, "{}")
        calendar()

        assertEquals(NOT_BOOKABLE, status(stay))
        assertEquals(listOf(saleabilityPath, calendarPath), paths())
    }

    @Test
    fun `a stay of 28 nights is still priced`() {
        saleable(saleability(true))

        assertEquals(FREE, status("$house?start=03-07-2027&nights=28&adult=2"))
        assertEquals(listOf(saleabilityPath), paths())
    }

    @Test
    fun `stays over 28 nights are only looked up in the calendar`() {
        saleable(saleability(true))
        calendar()

        assertEquals(BOOKED, status("$house?start=15-03-2027&nights=35&adult=2"))
        assertEquals(listOf(calendarPath), paths())
    }

    @Test
    fun `an unknown code is gone`() {
        server.on(saleabilityPath, 404, NovasolFixtures.UNKNOWN_CODE)

        assertEquals(GONE, status(stay))
        assertEquals(listOf(saleabilityPath), paths())
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "404 | <html>Not found</html>",
            "404 | {}",
            "500 | {}",
            "401 | {}",
            "200 | <html>captcha</html>",
            "200 | {}",
            "200 | {\"data\":{\"isSaleable\":\"yes\"}}",
        ],
    )
    fun `other saleability answers are unreachable without a second request`(
        httpStatus: Int,
        body: String,
    ) {
        server.on(saleabilityPath, httpStatus, body)
        calendar()

        assertEquals(UNREACHABLE, status(stay))
        assertEquals(listOf(saleabilityPath), paths())
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "",
            "{}",
            "[]",
            "null",
            "<html>captcha</html>",
            """{"error":[{"message":"boom"}]}""",
            """{"2027-03-01":{}}""",
            """{"2027-03-01":{"maxLengthOfStay":9},"later":{"maxLengthOfStay":9}}""",
            """{"2027-03-01":{"maxLengthOfStay":0}}""",
        ],
    )
    fun `an empty or unreadable calendar is unreachable, not booked`(body: String) {
        saleable(saleability(false))
        calendar(body)

        assertEquals(UNREACHABLE, status(taken))
        assertEquals(2, server.requests.size)
    }

    @Test
    fun `calendar errors are unreachable`() {
        saleable(saleability(false))
        server.on(calendarPath, 500, "{}")

        assertEquals(UNREACHABLE, status(taken))
        assertEquals(2, server.requests.size)
    }

    @Test
    fun `timeouts are unreachable and not repeated`() {
        server.hang(saleabilityPath)

        val result = checker(Duration.ofMillis(500)).check(stay) as CheckResult.Checked

        assertEquals(UNREACHABLE, result.status)
        assertEquals(1, server.requests.size)
    }

    // Blocks and redirects

    @ParameterizedTest
    @ValueSource(ints = [202, 403, 429, 503])
    fun `a blocked first query ends the check`(httpStatus: Int) {
        server.on(saleabilityPath, httpStatus, headers = mapOf("Retry-After" to "3600"))
        calendar()

        assertEquals(CheckResult.Blocked("status $httpStatus", Duration.ofHours(1)), checker.check(stay))
        assertEquals(listOf(saleabilityPath), paths())
    }

    @ParameterizedTest
    @ValueSource(ints = [202, 403, 429, 503])
    fun `a blocked calendar or page counts too`(httpStatus: Int) {
        saleable(saleability(false))
        server.on(calendarPath, httpStatus)
        server.on(pagePath, httpStatus)
        val expected = CheckResult.Blocked("status $httpStatus", null)

        assertEquals(expected, checker.check(stay))
        assertEquals(expected, checker.check(house))
        assertEquals(listOf(saleabilityPath, calendarPath, pagePath), paths())
    }

    @ParameterizedTest
    @ValueSource(ints = [200, 404, 429])
    fun `another website says nothing about Novasol`(httpStatus: Int) {
        // The same server, but under a name that does not stand for the requested host
        val elsewhere = "http://localhost:${server.port}/elsewhere"
        server.on(saleabilityPath, 302, headers = mapOf("Location" to elsewhere))
        server.on(pagePath, 302, headers = mapOf("Location" to elsewhere))
        server.on("/elsewhere", httpStatus, saleability(true))
        calendar()

        assertEquals(UNREACHABLE, status(stay))
        assertEquals(UNREACHABLE, status(house))
        assertTrue(calendarPath !in paths())
    }

    @Test
    fun `past dates are not requested`() {
        assertEquals(UNREACHABLE, status("$house?start=14-01-2027&nights=7&adult=2"))
        assertTrue(server.requests.isEmpty())
    }
}
