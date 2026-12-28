package er.codes.saltyvote.availability

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit

/**
 * Drives the availability check. Most runs do nothing: the service decides whether a check is due, because waiting
 * here would hold up the other scheduled jobs, which share one thread.
 */
@Component
@ConditionalOnProperty(prefix = "availability", name = ["enabled"], havingValue = "true", matchIfMissing = true)
class AvailabilityScheduler(
    private val availabilityCheckService: AvailabilityCheckService,
) {
    @Scheduled(initialDelay = 5, fixedDelay = 1, timeUnit = TimeUnit.MINUTES)
    fun checkNext() = availabilityCheckService.checkNext()
}
