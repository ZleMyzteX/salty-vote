package er.codes.saltyvote.scrape

import er.codes.saltyvote.jooq.tables.daos.VoteOptionExternalDataDao
import er.codes.saltyvote.jooq.tables.pojos.VoteOptionExternalData
import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.scrape.model.ScrapeDataEvent
import er.codes.saltyvote.scrape.model.ScrapeResult
import er.codes.saltyvote.scrape.service.ScrapeRetryService
import er.codes.saltyvote.scrape.service.ScrapeService
import er.codes.saltyvote.vote.VoteTestSupport
import org.jooq.JSONB
import org.junit.jupiter.api.BeforeEach
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyLong
import org.mockito.ArgumentMatchers.anyString
import org.mockito.Mockito.doAnswer
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.servlet.get
import java.math.BigDecimal
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Scraping is mocked, so the Airbnb links here are never requested. Queue and mock are not those of the application,
 * whose own scheduler runs on the real clock and would interfere.
 */
class ScrapeRetryBackoffTest : VoteTestSupport() {
    @Autowired lateinit var externalDataDao: VoteOptionExternalDataDao

    @Autowired lateinit var applicationRetryService: ScrapeRetryService

    private val start = Instant.parse("2026-12-10T10:00:00Z")
    private val link = "https://www.airbnb.com/rooms/42?check_in=2027-07-03&check_out=2027-07-10"
    private val newDates = "https://www.airbnb.com/rooms/42?check_in=2027-08-07&check_out=2027-08-14"
    private val otherListing = "https://www.airbnb.com/rooms/43"

    private val scraper = mock(ScrapeService::class.java)
    private val retryService by lazy { ScrapeRetryService(voteOptionsDao, externalDataDao, scraper) }
    private val scheduler by lazy { ScrapeRetryScheduler(scraper, retryService) }

    // Other tests leave options behind in the shared database, so every assertion is about one option
    private val scrapes = mutableListOf<ScrapeDataEvent>()
    private val pictureDownloads = mutableListOf<Long>()
    private var result = ScrapeResult.failure("timeout")

    @BeforeEach
    fun stubScraping() {
        `when`(scraper.canScrape(anyString())).thenReturn(true)
        doAnswer { call ->
            scrapes += call.getArgument<ScrapeDataEvent>(0)
            result
        }.`when`(scraper).scrape(anyEvent())
        doAnswer { call ->
            pictureDownloads += call.getArgument<Long>(0)
            ScrapeResult.failure("Picture download failed")
        }.`when`(scraper).retryPictureDownload(anyLong())
    }

    // Mockito matchers return null, which a Kotlin parameter would reject
    private fun anyEvent(): ScrapeDataEvent = any(ScrapeDataEvent::class.java) ?: ScrapeDataEvent("", 0)

    private fun option() = option(vote(user()), link)

    private fun tick(now: Instant) = scheduler.retry(ignoreBackoff = false, now = now)

    private fun fail(
        option: VoteOptions,
        now: Instant,
        url: String = link,
    ) = retryService.addFailedScrape(ScrapeDataEvent(url, option.id!!), "timeout", now = now)

    private fun scrapesOf(option: VoteOptions) = scrapes.filter { it.voteOptionId == option.id }.map { it.targetUrl }

    private fun changeLink(
        option: VoteOptions,
        newLink: String,
    ) {
        option.data = JSONB.valueOf("{${optionFields(newLink)}}")
        voteOptionsDao.update(option)
    }

    private fun storeScrapedData(option: VoteOptions) =
        externalDataDao.insert(
            VoteOptionExternalData(
                voteOptionId = option.id,
                sourceUrl = link,
                airbnbTitle = "Villa Floris",
                airbnbReviewCount = BigDecimal.ONE,
                airbnbStarRating = BigDecimal.ONE,
                airbnbPictureUrl = "https://example.invalid/p.jpg",
                rawPayload = JSONB.valueOf("{}"),
            ),
        )

    private fun minutes(value: Long): Duration = Duration.ofMinutes(value)

    @Test
    fun `the backoff doubles up to a day`() {
        assertEquals(
            listOf(5L, 10L, 20L, 40L, 80L, 160L, 320L, 640L, 1280L, 1440L, 1440L),
            (1..11).map { ScrapeRetryService.backoff(it).toMinutes() },
        )
        assertEquals(Duration.ofHours(24), ScrapeRetryService.backoff(1000))
    }

    @Test
    fun `a failed scrape is only retried once it is due`() {
        val option = option()
        fail(option, start)

        tick(start.plus(minutes(5)).minusSeconds(1))
        assertEquals(emptyList(), scrapesOf(option))
        assertTrue(retryService.isQueued(option.id!!))

        val due = start.plus(minutes(5))
        tick(due)
        assertEquals(listOf(link), scrapesOf(option))
        assertEquals(due.plus(minutes(10)), retryService.nextAttemptOf(option.id!!))
    }

    @Test
    fun `an exception while scraping counts as a failure`() {
        val option = option()
        doAnswer { error("connection reset") }.`when`(scraper).scrape(anyEvent())

        tick(start)

        assertEquals(start.plus(minutes(5)), retryService.nextAttemptOf(option.id!!))
    }

    @Test
    fun `an option without a recorded failure is tried at the next run`() {
        val option = option()

        tick(start)

        assertEquals(listOf(link), scrapesOf(option))
        assertEquals(start.plus(minutes(5)), retryService.nextAttemptOf(option.id!!))
    }

    @Test
    fun `a success resets the backoff`() {
        val option = option()
        repeat(4) { fail(option, start) }
        result = ScrapeResult.success()

        tick(start.plus(minutes(40)))
        assertEquals(listOf(link), scrapesOf(option))
        assertFalse(retryService.isQueued(option.id!!))
        assertNull(retryService.nextAttemptOf(option.id!!))

        val later = start.plus(Duration.ofDays(1))
        fail(option, later)
        assertEquals(later.plus(minutes(5)), retryService.nextAttemptOf(option.id!!))
    }

    @Test
    fun `a missing picture follows the same backoff`() {
        val option = option()
        storeScrapedData(option)

        generateSequence(start) { it.plus(minutes(5)) }.take(8).forEach(::tick)

        // After 0, 5, 15 and 35 minutes
        assertEquals(4, pictureDownloads.count { it == option.id })
        assertEquals(emptyList(), scrapesOf(option))
        assertEquals(start.plus(minutes(35 + 40)), retryService.nextAttemptOf(option.id!!))
    }

    @Test
    fun `a manual retry ignores the backoff and finds new options`() {
        val failed = option()
        repeat(5) { fail(failed, start) }
        val discovered = option()

        scheduler.retry(ignoreBackoff = true, now = start)

        assertEquals(listOf(link), scrapesOf(failed))
        assertEquals(listOf(link), scrapesOf(discovered))
    }

    @Test
    fun `the manual endpoint retries scrapes that are not due`() {
        val option = option()
        repeat(5) {
            applicationRetryService.addFailedScrape(ScrapeDataEvent(link, option.id!!), "timeout")
        }
        val requested = ConcurrentHashMap.newKeySet<Long>()
        doAnswer { call ->
            requested += call.getArgument<ScrapeDataEvent>(0).voteOptionId
            result
        }.`when`(scrapeService).scrape(anyEvent())

        mockMvc
            .get("/api/v1/votes/airbnb/enriched/retry-failed-scrapes") { header("Remote-User", user().username) }
            .andExpect { status { isOk() } }

        assertTrue(option.id!! in requested)
    }

    @Test
    fun `a listing that always fails is requested about ten times on the first day and once a day afterwards`() {
        val option = option()
        val requestsPerDay =
            (0L until 4L).map { day ->
                val before = scrapesOf(option).size
                (0L until 288L).forEach { tick(start.plus(Duration.ofDays(day)).plus(minutes(5 * it))) }
                scrapesOf(option).size - before
            }

        assertEquals(listOf(9, 1, 1, 1), requestsPerDay)
    }

    @Test
    fun `an old link queued again after a date change is refreshed and keeps its backoff`() {
        val option = option()
        repeat(3) { fail(option, start) }
        changeLink(option, newDates)

        tick(start.plus(minutes(5)))
        assertEquals(emptyList(), scrapesOf(option))
        assertEquals(start.plus(minutes(20)), retryService.nextAttemptOf(option.id!!))

        tick(start.plus(minutes(20)))
        assertEquals(listOf(newDates), scrapesOf(option))
        assertEquals(start.plus(minutes(20 + 40)), retryService.nextAttemptOf(option.id!!))
    }

    @Test
    fun `a queued link to a previous listing is never retried`() {
        val option = option()
        repeat(3) { fail(option, start) }
        changeLink(option, otherListing)

        tick(start)

        assertEquals(listOf(otherListing), scrapesOf(option))
        assertEquals(start.plus(minutes(5)), retryService.nextAttemptOf(option.id!!))
    }

    @Test
    fun `failures of a previous listing do not count for the new one`() {
        val option = option()
        repeat(3) { fail(option, start) }

        fail(option, start, otherListing)

        assertEquals(start.plus(minutes(5)), retryService.nextAttemptOf(option.id!!))
    }

    @Test
    fun `a paused website is tried again when the pause ends, without counting a failure`() {
        val option = option()
        repeat(3) { fail(option, start) }
        val pauseEnd = start.plus(Duration.ofHours(30))
        result = ScrapeResult.postponed(pauseEnd)

        tick(start.plus(minutes(20)))
        assertEquals(1, scrapesOf(option).size)
        assertEquals(pauseEnd, retryService.nextAttemptOf(option.id!!))

        tick(pauseEnd.minusSeconds(1))
        assertEquals(1, scrapesOf(option).size)

        result = ScrapeResult.failure("timeout")
        tick(pauseEnd)
        assertEquals(2, scrapesOf(option).size)
        assertEquals(pauseEnd.plus(minutes(40)), retryService.nextAttemptOf(option.id!!))
    }
}
