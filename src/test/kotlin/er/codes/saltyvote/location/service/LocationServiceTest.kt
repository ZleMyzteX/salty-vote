package er.codes.saltyvote.location.service

import er.codes.saltyvote.jooq.enums.LocationSource
import er.codes.saltyvote.location.LocationTestSupport
import er.codes.saltyvote.location.TravelProperties
import er.codes.saltyvote.location.model.OptionLocationDto
import er.codes.saltyvote.location.model.ScrapedLocation
import er.codes.saltyvote.location.model.SetLocationDto
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.web.server.ResponseStatusException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.test.fail

class LocationServiceTest : LocationTestSupport() {
    @Autowired lateinit var locationService: LocationService

    @Autowired lateinit var routeService: RouteService

    @Autowired lateinit var travelProperties: TravelProperties

    private val creator by lazy { user() }
    private val vote by lazy { vote(creator) }
    private val option by lazy { option(vote) }

    private val listingPin = ScrapedLocation(45.27, 14.27, "Medveja", "HR", approximate = true)
    private val userPin = SetLocationDto(45.3, 14.3, displayName = "Our guess", source = LocationSource.MANUAL_PIN)

    private fun location() = locationService.getLocationsForOptions(listOf(option.id!!))[option.id]

    private fun scrape(location: ScrapedLocation = listingPin) = locationService.upsertScraped(option.id!!, location)

    private fun setByUser(request: SetLocationDto = userPin) =
        locationService.setLocation(vote.id!!, option.id!!, request, creator.id)

    @Test
    fun `a scraped location fills an empty option`() {
        scrape()

        val location = location()!!
        assertEquals(listOf(45.27, 14.27), listOf(location.latitude, location.longitude))
        assertEquals(LocationSource.SCRAPED, location.source)
        assertTrue(location.approximate)
    }

    @Test
    fun `a scraped location never replaces one set by a user`() {
        setByUser()
        scrape()

        assertEquals(LocationSource.MANUAL_PIN, location()!!.source)
        assertEquals(45.3, location()!!.latitude)
    }

    @Test
    fun `a user replaces a scraped location`() {
        scrape()
        setByUser(userPin.copy(source = LocationSource.GEOCODED))

        assertEquals(LocationSource.GEOCODED, location()!!.source)
        assertEquals("Our guess", location()!!.displayName)
    }

    @Test
    fun `after deleting, the next scrape fills the location again`() {
        setByUser()
        locationService.deleteLocation(vote.id!!, option.id!!, creator.id)
        assertNull(location())

        scrape()
        assertEquals(LocationSource.SCRAPED, location()!!.source)
    }

    @Test
    fun `a listing with only a city is placed at the city centre`() {
        scrape(ScrapedLocation(null, null, "Medveja", "HR", approximate = false))

        val location = location()!!
        assertEquals(listOf(45.2706, 14.2681), listOf(location.latitude, location.longitude))
        assertTrue(location.approximate)
    }

    @Test
    fun `a listing without location leaves the option without one`() {
        scrape(ScrapedLocation(null, null, "Atlantis", null, approximate = false))

        assertNull(location())
    }

    @Test
    fun `changing the listing link drops a scraped location but keeps a user's`() {
        scrape()
        locationService.clearScraped(option.id!!)
        assertNull(location())

        setByUser()
        locationService.clearScraped(option.id!!)
        assertEquals(LocationSource.MANUAL_PIN, location()!!.source)
    }

    @Test
    fun `rejects coordinates out of range and the scraped source`() {
        assertFailsWith<ResponseStatusException> { setByUser(userPin.copy(latitude = 91.0)) }
        assertFailsWith<ResponseStatusException> { setByUser(userPin.copy(countryCode = "Croatia")) }
        assertFailsWith<ResponseStatusException> { setByUser(userPin.copy(source = LocationSource.SCRAPED)) }
    }

    @Test
    fun `shows straight-line distance at once and fills in the route by itself`() {
        scrape()
        assertEquals(366.0, location()!!.straightLineKm, 10.0)

        val location = awaitRoute()
        assertEquals("OK", location.routeStatus)
        assertEquals(472.3, location.routeDistanceKm)
        assertEquals(298, location.routeDurationMinutes)
    }

    @Test
    fun `a route from a previous origin is hidden and recomputed`() {
        scrape()
        awaitRoute()
        val vienna = travelProperties.origin.latitude
        try {
            travelProperties.origin.latitude = 47.07 // Graz

            assertNull(location()!!.routeStatus)
            assertTrue(option.id in routeService.optionsNeedingRoute(limit = 1000))
        } finally {
            travelProperties.origin.latitude = vienna
        }
    }

    // The route is computed asynchronously after each location change
    private fun awaitRoute(): OptionLocationDto {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            location()?.takeIf { it.routeStatus != null }?.let { return it }
            Thread.sleep(50)
        }
        fail("No route was computed")
    }
}
