package er.codes.saltyvote.availability

import org.springframework.stereotype.Component
import java.time.LocalDate

/** What to check for a link, and who checks it */
data class AvailabilityTarget(
    val checker: AvailabilityChecker,
    val target: String,
)

/**
 * The checkers that are switched on. Everything else goes through here instead of injecting the checkers, so that
 * the configuration applies to requests and dots alike.
 *
 * Keep a single constructor without default values: only then does Spring inject an empty list if there is no checker.
 */
@Component
class AvailabilityCheckers(
    checkers: List<AvailabilityChecker>,
    properties: AvailabilityProperties,
) {
    /** Empty if the feature is switched off */
    val enabled: List<AvailabilityChecker> =
        if (properties.enabled) checkers.filterNot { it.site in properties.disabledSites } else emptyList()

    /**
     * @param today the current date in UTC
     * @return null if no enabled checker supports the link or there is nothing to check
     */
    fun targetOf(
        link: String,
        today: LocalDate,
    ): AvailabilityTarget? =
        enabled.firstNotNullOfOrNull { checker ->
            checker.targetOf(link, today)?.let { AvailabilityTarget(checker, it) }
        }
}
