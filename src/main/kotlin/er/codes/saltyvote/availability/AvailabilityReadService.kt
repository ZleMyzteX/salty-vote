package er.codes.saltyvote.availability

import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.jooq.tables.pojos.Votes
import er.codes.saltyvote.jooq.tables.records.VoteOptionAvailabilityRecord
import er.codes.saltyvote.jooq.tables.references.VOTE_OPTION_AVAILABILITY
import er.codes.saltyvote.vote.model.getAirbnbLink
import org.jooq.DSLContext
import org.springframework.stereotype.Service
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Decides which options get a dot. The vote's vacation dates play no role, only the dates in the links do.
 */
@Service
class AvailabilityReadService(
    private val dsl: DSLContext,
    private val checkers: AvailabilityCheckers,
) {
    /**
     * @param today the current date in UTC
     * @return the last result by option id; options without a dot are missing
     */
    fun forOptions(
        vote: Votes,
        options: Collection<VoteOptions>,
        today: LocalDate = LocalDate.now(ZoneOffset.UTC),
    ): Map<Long, OptionAvailabilityDto> {
        if (vote.done == true) return emptyMap()

        val targets =
            options
                .mapNotNull { option ->
                    val target = option.getAirbnbLink()?.let { checkers.targetOf(it, today) } ?: return@mapNotNull null
                    option.id!! to target
                }.toMap()
        if (targets.isEmpty()) return emptyMap()

        return dsl
            .selectFrom(VOTE_OPTION_AVAILABILITY)
            .where(VOTE_OPTION_AVAILABILITY.VOTE_OPTION_ID.`in`(targets.keys))
            .fetch()
            .mapNotNull { row ->
                val (checker, target) = targets.getValue(row.voteOptionId!!)
                // The link changed since the check, so the result says nothing about the current one
                if (row.site != checker.site || row.target != target) return@mapNotNull null

                val status = AvailabilityStatus.entries.find { it.name == row.status } ?: return@mapNotNull null
                if (status == AvailabilityStatus.UNREACHABLE && !checker.showUnreachable) return@mapNotNull null

                val checkedAt = row.checkedAt ?: return@mapNotNull null
                row.voteOptionId!! to OptionAvailabilityDto(status, checkedAt, priceOf(row))
            }.toMap()
    }

    private fun priceOf(row: VoteOptionAvailabilityRecord): StayPriceDto? {
        val total = row.priceTotal ?: return null
        val nights = row.priceNights ?: return null
        return StayPriceDto(total, row.priceGuests, nights)
    }
}
