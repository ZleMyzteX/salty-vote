package er.codes.saltyvote.availability

import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.jooq.tables.pojos.Votes
import er.codes.saltyvote.jooq.tables.references.VOTE_OPTION_AVAILABILITY
import er.codes.saltyvote.vote.model.getAirbnbLink
import org.jooq.DSLContext
import org.springframework.stereotype.Service
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * Decides which options get a dot. The vote's vacation dates play no role, only the dates in the links do.
 */
@Service
class AvailabilityReadService(
    private val dsl: DSLContext,
    private val checkers: AvailabilityCheckers,
    private val recentResults: RecentResults,
    private val clock: Clock = Clock.systemUTC(),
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

        val rows =
            dsl
                .selectFrom(VOTE_OPTION_AVAILABILITY)
                .where(VOTE_OPTION_AVAILABILITY.VOTE_OPTION_ID.`in`(targets.keys))
                .fetch()
                .associateBy { it.voteOptionId!! }
        val now = clock.instant()

        return targets
            .mapNotNull { (optionId, target) ->
                val result =
                    rows[optionId]
                        // If the link changed since the check, the result says nothing about the current one
                        ?.takeIf { it.site == target.checker.site && it.target == target.target }
                        ?.toResult()
                        // Checked instantly when the link was entered, but the job has not updated the row yet
                        ?: recentResults.findForOption(target, now)
                        ?: return@mapNotNull null
                val isShown = result.status != AvailabilityStatus.UNREACHABLE || target.checker.showUnreachable
                if (isShown) optionId to result.toDto() else null
            }.toMap()
    }
}
