package er.codes.saltyvote.availability

import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** How to wait for another check; tests replace it to let the time pass at once */
fun interface CheckWaiter {
    /** Returns when [released] is counted down, at the latest after [atMost] */
    fun await(
        released: CountDownLatch,
        atMost: Duration,
    )
}

/**
 * Checks a listing as soon as someone enters its link, outside the irregular schedule of [AvailabilityCheckService].
 * That service sends the requests and decides whether one is allowed; this one waits until it is.
 */
@Service
class ListingCheckService(
    private val checkers: AvailabilityCheckers,
    private val availabilityCheckService: AvailabilityCheckService,
    private val clock: Clock = Clock.systemUTC(),
    private val waiter: CheckWaiter =
        CheckWaiter { released, atMost -> released.await(atMost.toNanos(), TimeUnit.NANOSECONDS) },
) {
    private val log = KotlinLogging.logger { }

    /**
     * Never throws because of the link, the website or the database: every outcome is a regular answer.
     * Must not be called within a transaction, whose connection would be held during the request.
     */
    fun check(link: String): ListingCheckDto {
        val today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC)
        val target = checkers.targetOf(link, today)
        if (target == null || !target.checker.hasDates(target.target)) {
            return ListingCheckDto(ListingCheckOutcome.NOTHING_TO_CHECK)
        }

        val result =
            try {
                availabilityCheckService.findRecent(target) ?: checkOrWait(target)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                null
            } catch (e: Exception) {
                log.error(e) { "Could not check ${target.target} instantly" }
                null
            }
        // Also tells that there was no answer: unlike with a saved option, someone is waiting for it
        return result?.let { ListingCheckDto(ListingCheckOutcome.CHECKED, it.toDto()) }
            ?: ListingCheckDto(ListingCheckOutcome.NOT_NOW)
    }

    private fun checkOrWait(target: AvailabilityTarget): AvailabilityResult? {
        val deadline = clock.instant() + MAX_WAIT
        while (true) {
            // Decides anew after every wait: meanwhile the result may have arrived, or the site may have blocked us
            when (val attempt = availabilityCheckService.checkNow(target, remainingUntil(deadline))) {
                is InstantCheck.Answered -> {
                    return attempt.result
                }

                InstantCheck.Refused -> {
                    return null
                }

                is InstantCheck.Busy -> {
                    val remaining = remainingUntil(deadline)
                    if (remaining.isZero) return null
                    waiter.await(attempt.released, attempt.atMost?.coerceAtMost(remaining) ?: remaining)
                }
            }
        }
    }

    private fun remainingUntil(deadline: Instant): Duration =
        Duration.between(clock.instant(), deadline).coerceAtLeast(Duration.ZERO)

    private companion object {
        val MAX_WAIT: Duration = Duration.ofSeconds(10)
    }
}
