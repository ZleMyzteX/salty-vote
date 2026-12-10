package er.codes.saltyvote.location

import er.codes.saltyvote.location.service.RouteService
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component
import java.util.concurrent.TimeUnit

/**
 * Fills routes that failed or were never computed, and recomputes all of them after the origin changed.
 * Sequential and in small batches: the public OSRM server is shared.
 */
@Component
class RouteRefreshScheduler(
    private val routeService: RouteService,
) {
    private val log = KotlinLogging.logger { }

    @Scheduled(initialDelay = 1, fixedDelay = 10, timeUnit = TimeUnit.MINUTES)
    fun refreshRoutes() {
        val optionIds = routeService.optionsNeedingRoute(BATCH_SIZE)
        if (optionIds.isEmpty()) return

        log.info { "Computing routes for ${optionIds.size} option(s)" }
        optionIds.forEach { optionId ->
            runCatching { routeService.compute(optionId) }
                .onFailure { log.error(it) { "Route computation failed for option $optionId" } }
        }
    }

    private companion object {
        const val BATCH_SIZE = 20
    }
}
