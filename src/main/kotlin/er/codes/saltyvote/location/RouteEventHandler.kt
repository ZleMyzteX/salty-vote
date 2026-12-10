package er.codes.saltyvote.location

import er.codes.saltyvote.location.model.LocationChangedEvent
import er.codes.saltyvote.location.service.RouteService
import org.springframework.scheduling.annotation.Async
import org.springframework.stereotype.Component
import org.springframework.transaction.event.TransactionalEventListener

@Component
class RouteEventHandler(
    private val routeService: RouteService,
) {
    // After commit, so the other thread sees the new location; immediately when there is no transaction
    @Async("scrapeTaskExecutor")
    @TransactionalEventListener(fallbackExecution = true)
    fun onLocationChanged(event: LocationChangedEvent) {
        routeService.compute(event.voteOptionId)
    }
}
