package er.codes.saltyvote.availability

import java.time.Duration
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class RecentResultsTest {
    private val now = Instant.parse("2027-01-01T12:00:00Z")
    private val target = AvailabilityTarget(StubAvailabilityChecker(), "listing")
    private val results = RecentResults()

    private fun result(
        checkedAt: Instant,
        status: AvailabilityStatus = AvailabilityStatus.FREE,
    ) = AvailabilityResult("stub", "listing", status, null, null, checkedAt, checkedAt + Duration.ofHours(18))

    @Test
    fun `a result expires after an hour`() {
        results.put(result(now), now)

        assertEquals(now, results.find(target, now + RecentResults.MAX_AGE)?.checkedAt)
        assertNull(results.find(target, now + RecentResults.MAX_AGE + Duration.ofMillis(1)))
        assertEquals(emptyList(), results.allForOptions(now + RecentResults.MAX_AGE + Duration.ofMillis(1)))
    }

    @Test
    fun `an older result does not replace a newer one`() {
        results.put(result(now), now)
        results.put(result(now - Duration.ofMinutes(5), AvailabilityStatus.BOOKED), now)

        assertEquals(AvailabilityStatus.FREE, results.find(target, now)?.status)
    }

    @Test
    fun `an unreachable listing is no result for options`() {
        results.put(result(now, AvailabilityStatus.UNREACHABLE), now)

        assertEquals(AvailabilityStatus.UNREACHABLE, results.find(target, now)?.status)
        assertNull(results.findForOption(target, now))
        assertEquals(emptyList(), results.allForOptions(now))
    }
}
