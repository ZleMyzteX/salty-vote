package er.codes.saltyvote.scrape.service

import er.codes.saltyvote.jooq.enums.LocationSource
import er.codes.saltyvote.jooq.tables.daos.VoteOptionExternalDataDao
import er.codes.saltyvote.jooq.tables.pojos.VoteOptionExternalData
import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.location.LocationTestSupport
import er.codes.saltyvote.location.model.ScrapedLocation
import er.codes.saltyvote.location.service.LocationService
import org.jooq.JSONB
import org.springframework.beans.factory.annotation.Autowired
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LocationRetryServiceTest : LocationTestSupport() {
    @Autowired lateinit var locationRetryService: LocationRetryService

    @Autowired lateinit var locationService: LocationService

    @Autowired lateinit var externalDataDao: VoteOptionExternalDataDao

    // No scraper handles this host, so a rescrape fails at once instead of going online
    private val link = "https://example.invalid/listing/1"

    private fun scrapedOption(locationJson: String?): VoteOptions {
        val option = option(vote(user()))
        option.data = JSONB.valueOf("""{"airbnbLink":"$link"}""")
        voteOptionsDao.update(option)
        externalDataDao.insert(
            VoteOptionExternalData(
                voteOptionId = option.id,
                sourceUrl = link,
                airbnbTitle = "Villa Floris",
                airbnbReviewCount = BigDecimal.ONE,
                airbnbStarRating = BigDecimal.ONE,
                airbnbPictureUrl = "https://example.invalid/p.jpg",
                rawPayload = JSONB.valueOf("""{"name":"Villa Floris","location":${locationJson ?: "null"}}"""),
            ),
        )
        return option
    }

    private fun locationOf(option: VoteOptions) = locationService.getLocationsForOptions(listOf(option.id!!))[option.id]

    @Test
    fun `a location the geocoder missed is taken from the stored scrape`() {
        val option =
            scrapedOption(
                """{"latitude":null,"longitude":null,"city":"Medveja","countryCode":"HR","approximate":false}""",
            )

        locationRetryService.retryMissingLocations(limit = 100)

        val location = locationOf(option)!!
        assertEquals(LocationSource.SCRAPED, location.source)
        assertEquals(45.2706, location.latitude)
        assertNull(locationRetryService.nextAttemptOf(option.id!!))
    }

    @Test
    fun `an option that stays without location is tried less and less often`() {
        val option = scrapedOption(null)
        val start = Instant.parse("2026-12-10T10:00:00Z")

        locationRetryService.retryMissingLocations(limit = 100, now = start)
        assertNull(locationOf(option))
        assertEquals(start.plus(Duration.ofHours(1)), locationRetryService.nextAttemptOf(option.id!!))

        // Not due yet: the backoff stays as it is
        locationRetryService.retryMissingLocations(limit = 100, now = start.plusSeconds(60))
        assertEquals(start.plus(Duration.ofHours(1)), locationRetryService.nextAttemptOf(option.id!!))

        val second = start.plus(Duration.ofHours(1))
        locationRetryService.retryMissingLocations(limit = 100, now = second)
        assertEquals(second.plus(Duration.ofHours(2)), locationRetryService.nextAttemptOf(option.id!!))
    }

    @Test
    fun `an option located in the meantime is forgotten`() {
        val option = scrapedOption(null)
        locationRetryService.retryMissingLocations(limit = 100, now = Instant.parse("2026-12-10T10:00:00Z"))
        assertNotNull(locationRetryService.nextAttemptOf(option.id!!))

        locationService.upsertScraped(
            option.id!!,
            ScrapedLocation(45.27, 14.27, "Medveja", "HR", approximate = true),
        )
        locationRetryService.retryMissingLocations(limit = 100)

        assertNull(locationRetryService.nextAttemptOf(option.id!!))
    }

    @Test
    fun `the backoff doubles up to a day`() {
        assertEquals(
            listOf(1L, 2L, 4L, 8L, 16L, 24L, 24L),
            (1..7).map { LocationRetryService.backoff(it).toHours() },
        )
    }
}
