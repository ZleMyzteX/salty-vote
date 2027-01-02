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
import er.codes.saltyvote.availability.AvailabilityStatus.LISTED
import er.codes.saltyvote.availability.AvailabilityStatus.UNREACHABLE
import er.codes.saltyvote.availability.CheckResult
import er.codes.saltyvote.availability.StayPrice
import er.codes.saltyvote.availability.airbnb.AirbnbCalendarFixture.aroundBooking
import er.codes.saltyvote.availability.airbnb.AirbnbPriceFixture.bookable
import er.codes.saltyvote.availability.airbnb.AirbnbPriceFixture.notBookable
import er.codes.saltyvote.scrape.scrapers.ListingTestServer
import er.codes.saltyvote.scrape.scrapers.ListingTestServer.Companion.LISTING_PAGE
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.slf4j.LoggerFactory
import org.springframework.boot.test.system.CapturedOutput
import org.springframework.boot.test.system.OutputCaptureExtension
import java.math.BigDecimal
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

/** The booking box is asked first, and the calendar only without a clear yes */
@ExtendWith(OutputCaptureExtension::class)
class AirbnbPriceCheckTest {
    private val server = ListingTestServer()
    private val today = LocalDate.parse("2027-01-15")
    private val properties =
        AvailabilityProperties().apply {
            airbnb.calendarOperationId = "op1"
            airbnb.priceOperationId = "op2"
            airbnb.apiKey = "key1"
        }
    private val calendarPath = "/api/v3/StaysPdpAtomicAvailabilityCalendarV2Query/op1"
    private val pricePath = "/api/v3/StaysPdpBookItQuery/op2"
    private val roomPath = "/rooms/123"
    private val checker = checker()

    private val room = "https://www.airbnb.com/rooms/123"
    private val share = "https://www.airbnb.co.uk/l/AbC"
    private val freeStay = "check_in=2027-05-15&check_out=2027-05-18"
    private val bookedStay = "check_in=2027-05-15&check_out=2027-05-19"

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

    private fun check(target: String) = checker.check(target) as CheckResult.Checked

    private fun paths() = server.requests.map { it.uri.path }

    private fun price(body: String = bookable(listOf("€1,005.00"), "€1,005")) = server.on(pricePath, body = body)

    private fun calendar() = server.on(calendarPath, body = AirbnbCalendarFixture.json(aroundBooking))

    private fun shareLinkTo(query: String) {
        server.on("/l/AbC", status = 302, headers = mapOf("Location" to "$roomPath$query"))
        server.on(roomPath, body = LISTING_PAGE)
    }

    private fun variables(): JsonNode = json(query().getValue("variables"))

    private fun query(): Map<String, String> =
        server.requests
            .single { it.uri.path == pricePath }
            .uri.rawQuery
            .split('&')
            .associate { it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), Charsets.UTF_8) }

    private fun json(text: String): JsonNode = ObjectMapper().readTree(text)

    // Stays that can be booked

    @Test
    fun `a free stay needs one request and has a price`() {
        price()

        assertEquals(
            CheckResult.Checked(FREE, price = StayPrice(BigDecimal("1005.00"), guests = 4, nights = 3)),
            checker.check("$room?$freeStay&adults=2&children=2&infants=1&pets=1"),
        )
        assertEquals(listOf(pricePath), paths())
    }

    @Test
    fun `without guests in the link the price is for one adult`() {
        price(bookable(listOf("€785.00"), "€785"))

        assertEquals(StayPrice(BigDecimal("785.00"), guests = null, nights = 3), check("$room?$freeStay").price)
        assertEquals(json("""{"numberOfAdults":1}"""), variables()["guestCounts"])
    }

    @Test
    fun `the query is the one that was observed`() {
        price()

        check("$room?check_in=2027-07-05&check_out=2027-07-10&adults=2&children=2")

        val query = query()
        assertEquals(setOf("operationName", "locale", "currency", "variables", "extensions"), query.keys)
        assertEquals("StaysPdpBookItQuery", query["operationName"])
        assertEquals("en", query["locale"])
        assertEquals("EUR", query["currency"])
        assertEquals(
            json("""{"persistedQuery":{"version":1,"sha256Hash":"op2"}}"""),
            json(query.getValue("extensions")),
        )
        val id = Base64.getEncoder().encodeToString("DemandStayListing:123".toByteArray())
        assertEquals(
            json(
                """
                {"id":"$id",
                 "dateRange":{"startDate":"2027-07-05","endDate":"2027-07-10"},
                 "guestCounts":{"numberOfAdults":2,"numberOfChildren":2},
                 "includePdpMigrationBookItSidebarFragment":true,
                 "includePdpMigrationBookItCalendarSheetFragment":false,"includePdpMigrationBookItFloatingFooterFragment":false,
                 "includePdpMigrationBookItNavFragment":false,"includeGalleryBookItCtaFragment":false,
                 "includeGalleryBookItCalendarSheetFragment":false,"includeOverviewMerchandisingTipsFragment":false,
                 "includeStaysPdpPriceHeatmapFragment":false,"logEntityPricingViewEvent":false,"p3ImpressionId":"",
                 "targetPromotion":null,"priceHeatmapDateRange":null,"selectedCancellationPolicyId":null,"causeId":null,
                 "selectedGuestOptionId":null,"selectedBookableOptionId":null,"federatedSearchId":null,"interactionType":null}
                """,
            ),
            variables(),
        )
        assertEquals(
            "key1",
            server.requests
                .single()
                .headers["x-airbnb-api-key"],
        )
    }

    @Test
    fun `all guests are part of the query`() {
        price()

        check("$room?$freeStay&adults=4&children=3&infants=2&pets=1")

        assertEquals(
            json("""{"numberOfAdults":4,"numberOfChildren":3,"numberOfInfants":2,"numberOfPets":1}"""),
            variables()["guestCounts"],
        )
    }

    // Reading the price

    @Test
    fun `the price includes taxes and is not rounded`() {
        price(bookable(listOf("€1,047.20"), "€1,048", mapOf("5 nights" to "€952.00", "Taxes" to "€95.20")))

        assertEquals(BigDecimal("1047.20"), check("$room?$freeStay").price?.total)
    }

    @Test
    fun `the price includes discounts`() {
        price(bookable(listOf("€633.75"), "€634", mapOf("7 nights" to "€665.00", "Long stay discount" to "−€31.25")))

        assertEquals(BigDecimal("633.75"), check("$room?$freeStay").price?.total)
    }

    @Test
    fun `without one readable exact total the headline counts`() {
        listOf(emptyList(), listOf(null), listOf("1.047,20 €"), listOf("€1,047.20", "€300.00")).forEach {
            price(bookable(it, "€1,048"))

            assertEquals(BigDecimal("1048"), check("$room?$freeStay").price?.total, "$it")
        }
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = ["€5 | 5", "€785 | 785", "€785.50 | 785.50", "€1,005 | 1005", "€999,999.99 | 999999.99"],
    )
    fun `prices in the english format are read`(
        text: String,
        expected: BigDecimal,
    ) {
        price(bookable(listOf(text), null))

        assertEquals(expected, check("$room?$freeStay").price?.total)
    }

    @ParameterizedTest
    @ValueSource(
        strings = [
            "", "€", "785", "785 €", "785 EUR", "$785", "US$785",
            "€785 total", "€ 785", "-€785", "€-785", "€0", "€0.00", "€1.005",
            "€1.005,00", "€1,00", "€1,0050", "€1005", "€785.5", "€785.500", "€785,",
            "€1,000,000", "€1K", "€700 - €785", "€٧٨٥",
        ],
    )
    fun `anything else is an unknown price of a free stay`(
        text: String,
        output: CapturedOutput,
    ) {
        price(bookable(listOf(text), text))

        assertEquals(CheckResult.Checked(FREE), checker.check("$room?$freeStay"))
        assertEquals(listOf(pricePath), paths())
        assertTrue("No readable price for Airbnb room 123" in output.all)
    }

    @Test
    fun `a free stay without any price fields is still free`() {
        price("""{"data":{"node":{"pdpPresentation":{"bookIt":{"availability":{"isAvailable":true}}}}}}""")

        assertEquals(CheckResult.Checked(FREE), checker.check("$room?$freeStay"))
        assertEquals(1, server.requests.size)
    }

    // The calendar decides

    @ParameterizedTest
    @CsvSource(
        "DATE, Those dates are not available, 2027-05-15, 2027-05-19, BOOKED",
        "DATE, Minimum stay is 5 nights, 2027-05-16, 2027-05-18, NOT_BOOKABLE",
        "GUEST, Maximum number of guests is 4, 2027-05-15, 2027-05-18, FREE",
        "OTHER, , 2027-05-15, 2027-05-18, FREE",
    )
    fun `if the booking box says no, the calendar tells why`(
        reason: String,
        message: String?,
        checkIn: String,
        checkOut: String,
        expected: AvailabilityStatus,
    ) {
        price(notBookable(reason, message))
        calendar()

        assertEquals(
            CheckResult.Checked(expected),
            checker.check("$room?check_in=$checkIn&check_out=$checkOut&adults=16"),
        )
        assertEquals(listOf(pricePath, calendarPath), paths())
    }

    @ParameterizedTest
    @ValueSource(strings = ["\"true\"", "1", "null", "{}"])
    fun `only a real boolean is a yes`(isAvailable: String) {
        val value = ObjectMapper().readValue(isAvailable, Any::class.java)
        price(bookable(listOf("€785.00"), "€785", isAvailable = value))
        calendar()

        assertEquals(CheckResult.Checked(BOOKED), checker.check("$room?$bookedStay"))
        assertEquals(listOf(pricePath, calendarPath), paths())
    }

    @ParameterizedTest
    @CsvSource(
        delimiter = '|',
        value = [
            "200 |",
            "200 | <html>captcha</html>",
            "200 | []",
            "200 | null",
            "200 | {}",
            """200 | {"data":{"node":{"pdpPresentation":null}}}""",
            """200 | {"errors":[{"extensions":{"errorType":"INTERNAL"}}]}""",
            "400 | {}",
            "404 | {}",
            "500 | {}",
        ],
    )
    fun `after an unexpected price answer the calendar decides`(
        httpStatus: Int,
        body: String?,
        output: CapturedOutput,
    ) {
        server.on(pricePath, status = httpStatus, body = body.orEmpty())
        calendar()

        assertEquals(CheckResult.Checked(FREE), checker.check("$room?$freeStay"))
        assertEquals(listOf(pricePath, calendarPath), paths())
        assertTrue("Unexpected price answer for Airbnb room 123, status $httpStatus" in output.all)
    }

    @Test
    fun `after a timeout of the price query the calendar decides`() {
        calendar()
        val checker = checker(Duration.ofMillis(500))

        server.hang(pricePath)
        assertEquals(CheckResult.Checked(FREE), checker.check("$room?$freeStay"))
        server.stallBody(pricePath, 200)
        assertEquals(CheckResult.Checked(BOOKED), checker.check("$room?$bookedStay"))

        assertEquals(listOf(pricePath, calendarPath, pricePath, calendarPath), paths())
    }

    @Test
    fun `after a broken connection the calendar decides`() {
        // Closed without an answer
        server.onExchange(pricePath) { it.close() }
        calendar()

        assertEquals(CheckResult.Checked(FREE), checker.check("$room?$freeStay"))
        assertEquals(1, paths().count { it == calendarPath })
    }

    @Test
    fun `a denied calendar after a no of the booking box is the third and last request`() {
        price(notBookable("DATE", null))
        server.on(calendarPath, body = AirbnbPriceFixture.PERMISSION_DENIED)
        server.on(roomPath, status = 404)

        assertEquals(AvailabilityStatus.GONE, check("$room?$freeStay").status)
        assertEquals(listOf(pricePath, calendarPath, roomPath), paths())
    }

    // Permission denied

    @ParameterizedTest
    @CsvSource("404, GONE", "410, GONE", "200, UNREACHABLE", "500, UNREACHABLE")
    fun `a denied price query is confirmed with the page and not with the calendar`(
        httpStatus: Int,
        expected: AvailabilityStatus,
    ) {
        price(AirbnbPriceFixture.PERMISSION_DENIED)
        calendar()
        server.on(roomPath, status = httpStatus, body = LISTING_PAGE)

        assertEquals(expected, check("$room?$freeStay").status)
        assertEquals(listOf(pricePath, roomPath), paths())
    }

    @Test
    fun `a block while confirming a denied price query counts too`() {
        price(AirbnbPriceFixture.PERMISSION_DENIED)
        server.on(roomPath, status = 429, headers = mapOf("Retry-After" to "60"))

        assertEquals(CheckResult.Blocked("status 429", Duration.ofMinutes(1)), checker.check("$room?$freeStay"))
        assertEquals(listOf(pricePath, roomPath), paths())
    }

    // Blocks

    @ParameterizedTest
    @ValueSource(ints = [403, 429, 503])
    fun `a refused price query blocks the site without asking the calendar`(httpStatus: Int) {
        server.on(pricePath, status = httpStatus, body = "{}", headers = mapOf("Retry-After" to "3600"))
        calendar()

        assertEquals(CheckResult.Blocked("status $httpStatus", Duration.ofHours(1)), checker.check("$room?$freeStay"))
        assertEquals(listOf(pricePath), paths())
    }

    @Test
    fun `a refused price query counts even if its body never arrives`() {
        server.stallBody(pricePath, 429)
        calendar()

        val result = checker(Duration.ofMillis(500)).check("$room?$freeStay")

        assertEquals(CheckResult.Blocked("status 429", null), result)
        assertEquals(listOf(pricePath), paths())
    }

    // Switched off or outdated

    @Test
    fun `an outdated price query is reported once and leaves the calendar working`() {
        server.on(pricePath, status = 400, body = AirbnbPriceFixture.OUTDATED)
        calendar()

        val events =
            logOf(AirbnbPriceClient::class.java) {
                assertEquals(CheckResult.Checked(FREE), checker.check("$room?$freeStay"))
                assertEquals(CheckResult.Checked(BOOKED), checker.check("$room?$bookedStay"))
                assertEquals(CheckResult.Checked(FREE), checker.check("$room?$freeStay"))
            }

        assertEquals(listOf(pricePath, calendarPath, calendarPath, calendarPath), paths())
        val event = events.single()
        assertEquals(Level.ERROR, event.level)
        assertTrue("availability.airbnb.price-operation-id" in event.formattedMessage)
    }

    @Test
    fun `an outdated calendar query leaves the price query working`() {
        price(notBookable("DATE", null))
        server.on(calendarPath, status = 400, body = AirbnbPriceFixture.OUTDATED)

        repeat(2) { assertEquals(UNREACHABLE, check("$room?$freeStay").status) }
        assertEquals(listOf(pricePath, calendarPath, pricePath), paths())

        price()
        assertEquals(BigDecimal("1005.00"), check("$room?$freeStay").price?.total)
    }

    private fun logOf(
        type: Class<*>,
        action: () -> Unit,
    ): List<ILoggingEvent> {
        val logger = LoggerFactory.getLogger(type) as Logger
        val log = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(log)
        try {
            action()
        } finally {
            logger.detachAppender(log)
        }
        return log.list
    }

    @ParameterizedTest
    @ValueSource(strings = ["", " "])
    fun `without an operation id there is no price query`(operationId: String) {
        properties.airbnb.priceOperationId = operationId
        calendar()

        assertEquals(CheckResult.Checked(FREE), checker.check("$room?$freeStay&adults=2"))
        assertEquals(listOf(calendarPath), paths())
    }

    // Links without dates and share links

    @Test
    fun `links without dates cause no price query`() {
        server.on(roomPath, body = LISTING_PAGE)

        assertEquals(CheckResult.Checked(LISTED), checker.check(room))
        assertEquals(listOf(roomPath), paths())
    }

    @Test
    fun `share links take dates and guests from the final url`() {
        shareLinkTo("?$freeStay&adults=3&children=1")
        price()

        assertEquals(
            CheckResult.Checked(FREE, price = StayPrice(BigDecimal("1005.00"), guests = 4, nights = 3)),
            checker.check(share),
        )
        assertEquals(listOf("/l/AbC", roomPath, pricePath), paths())
        assertEquals(json("""{"numberOfAdults":3,"numberOfChildren":1}"""), variables()["guestCounts"])
    }

    @Test
    fun `share links prefer their own dates and guests`() {
        shareLinkTo("?$bookedStay&adults=3&children=1")
        price()

        assertEquals(StayPrice(BigDecimal("1005.00"), guests = 2, nights = 3), check("$share?$freeStay&adults=2").price)
        assertEquals(json("""{"numberOfAdults":2}"""), variables()["guestCounts"])
        assertEquals(json("""{"startDate":"2027-05-15","endDate":"2027-05-18"}"""), variables()["dateRange"])
    }

    @Test
    fun `share links with dates take only the guests from the final url`() {
        shareLinkTo("?$bookedStay&adults=3")
        price()

        assertEquals(StayPrice(BigDecimal("1005.00"), guests = 3, nights = 3), check("$share?$freeStay").price)
    }

    @Test
    fun `share links need at most three requests`() {
        shareLinkTo("")
        price(notBookable("DATE", null))
        server.on(calendarPath, body = AirbnbPriceFixture.PERMISSION_DENIED)

        assertEquals(UNREACHABLE, check("$share?$freeStay").status)
        // The redirect belongs to the page request
        assertEquals(listOf("/l/AbC", roomPath, pricePath, calendarPath), paths())
    }

    @Test
    fun `a denied price query behind a share link uses the page that is already there`() {
        shareLinkTo("")
        price(AirbnbPriceFixture.PERMISSION_DENIED)
        calendar()

        assertEquals(UNREACHABLE, check("$share?$freeStay").status)
        assertEquals(listOf("/l/AbC", roomPath, pricePath), paths())
    }

    @Test
    fun `share links without future dates cause no price query`() {
        shareLinkTo("?check_in=2027-01-14&check_out=2027-01-20&adults=2")

        assertEquals(LISTED, check(share).status)
        assertEquals(listOf("/l/AbC", roomPath), paths())
        assertNull(check(share).price)
    }
}
