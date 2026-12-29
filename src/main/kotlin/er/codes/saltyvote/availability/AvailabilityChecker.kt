package er.codes.saltyvote.availability

import java.time.Duration
import java.time.LocalDate

/**
 * Checks listings of one website. Supporting another website means adding one more implementation as a component.
 */
interface AvailabilityChecker {
    /** Stable id, stored with every result and used in `availability.disabled-sites`, e.g. "airbnb" */
    val site: String

    /** Whether users see that a check got no answer. For most websites that is no news, so no dot is shown. */
    val showUnreachable: Boolean get() = false

    /**
     * The canonical listing plus dates, so that links with the same meaning share one check.
     * Called for every link on every page view: must not throw or send requests.
     *
     * @return null if the link is not of this site or there is nothing to check (dates in the past)
     */
    fun targetOf(
        link: String,
        today: LocalDate,
    ): String?

    /**
     * Asks the website about a target returned by [targetOf]. Never throws for HTTP or network errors.
     */
    fun check(target: String): CheckResult
}

/** What a check found out about a listing on the dates in its link */
enum class AvailabilityStatus {
    /** Every night is free and the stay is allowed */
    FREE,

    /** The listing is online, but the link has no dates to check */
    LISTED,

    /** At least one night is taken */
    BOOKED,

    /** The nights are free, but the length of stay or the arrival or departure day is not allowed */
    NOT_BOOKABLE,

    /** The listing no longer exists */
    GONE,

    /** No reliable answer */
    UNREACHABLE,
}

/** Outcome of [AvailabilityChecker.check] */
sealed interface CheckResult {
    /** @param detail for logs and debugging, never shown to users */
    data class Checked(
        val status: AvailabilityStatus,
        val detail: String? = null,
    ) : CheckResult

    /**
     * The website refuses requests, so all its checks have to pause. Stored as [AvailabilityStatus.UNREACHABLE].
     *
     * @param retryAfter the pause the website asked for, if any
     */
    data class Blocked(
        val detail: String,
        val retryAfter: Duration?,
    ) : CheckResult
}
