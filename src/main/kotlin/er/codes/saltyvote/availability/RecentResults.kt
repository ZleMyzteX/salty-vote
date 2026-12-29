package er.codes.saltyvote.availability

import er.codes.saltyvote.jooq.tables.records.VoteOptionAvailabilityRecord
import org.springframework.stereotype.Component
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.ConcurrentHashMap

/**
 * What a check found out about a target, in the form in which it is stored.
 *
 * @param site value of [AvailabilityChecker.site]
 * @param target value of [AvailabilityChecker.targetOf]
 * @param detail for logs and debugging, never shown to users
 * @param nextCheckAt when the options with this target are to be checked again
 */
data class AvailabilityResult(
    val site: String,
    val target: String,
    val status: AvailabilityStatus,
    val detail: String?,
    val price: StayPrice?,
    val checkedAt: Instant,
    val nextCheckAt: Instant,
) {
    fun toDto() =
        OptionAvailabilityDto(
            status,
            checkedAt.atOffset(ZoneOffset.UTC),
            price?.let { StayPriceDto(it.total, it.guests, it.nights) },
        )
}

/** @return null if the row has no result yet */
fun VoteOptionAvailabilityRecord.toResult(): AvailabilityResult? {
    val status = AvailabilityStatus.entries.find { it.name == status } ?: return null
    val checkedAt = checkedAt?.toInstant() ?: return null
    val total = priceTotal
    val nights = priceNights
    val price = if (total != null && nights != null) StayPrice(total, priceGuests, nights) else null
    return AvailabilityResult(site!!, target!!, status, detail, price, checkedAt, nextCheckAt!!.toInstant())
}

/**
 * The results of the last hour by target. They bridge the time between the check of a pasted link and the row of the
 * option saved with it, which the job creates up to a minute later.
 *
 * Thread-safe and never blocks, so it can be used with or without a database connection.
 */
@Component
class RecentResults {
    private val results = ConcurrentHashMap<Pair<String, String>, AvailabilityResult>()

    /** Keeps the newer result if there already is one for the target, and forgets the expired ones of all targets */
    fun put(
        result: AvailabilityResult,
        now: Instant,
    ) {
        results.values.removeIf { it.isExpired(now) }
        results.merge(result.site to result.target, result) { old, new -> maxOf(old, new, compareBy { it.checkedAt }) }
    }

    /** Includes [AvailabilityStatus.UNREACHABLE], which only answers repeated instant checks */
    fun find(
        target: AvailabilityTarget,
        now: Instant,
    ): AvailabilityResult? = results[target.checker.site to target.target]?.takeUnless { it.isExpired(now) }

    /** The result an option without its own takes over: one that got no answer is not worth it, a new check is due */
    fun findForOption(
        target: AvailabilityTarget,
        now: Instant,
    ): AvailabilityResult? = find(target, now)?.takeIf { it.isForOptions() }

    /** All results that [findForOption] can return */
    fun allForOptions(now: Instant): List<AvailabilityResult> =
        results.values.filter { !it.isExpired(now) && it.isForOptions() }

    private fun AvailabilityResult.isExpired(now: Instant) = checkedAt < now - MAX_AGE

    private fun AvailabilityResult.isForOptions() = status != AvailabilityStatus.UNREACHABLE

    companion object {
        val MAX_AGE: Duration = Duration.ofHours(1)
    }
}
