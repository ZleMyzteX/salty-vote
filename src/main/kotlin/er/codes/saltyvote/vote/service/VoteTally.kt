package er.codes.saltyvote.vote.service

import er.codes.saltyvote.jooq.enums.VoteType
import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.jooq.tables.pojos.VoteSubmissionEntries
import er.codes.saltyvote.vote.model.VoteOptionResultDto

/**
 * Aggregates the submissions of a vote, best option first.
 *
 * In ranking votes an option that a voter did not rank, because it was added after they voted, counts as last place.
 * Otherwise a late option ranked first by a single voter would beat everything else.
 *
 * @param submissions the entries of each submission, one list per voter
 */
fun tallyResults(
    voteType: VoteType,
    options: List<VoteOptions>,
    submissions: List<List<VoteSubmissionEntries>>,
): List<VoteOptionResultDto> {
    val optionIds = options.map { it.id!! }.toSet()
    val positions =
        if (voteType == VoteType.RANKING) {
            submissions.map { positionsOf(it, optionIds) }
        } else {
            emptyList()
        }

    val results =
        options.map { option ->
            val optionId = option.id!!
            val voteCount =
                submissions.sumOf { entries ->
                    entries.count {
                        it.optionId == optionId &&
                            it.selected == true
                    }
                }

            VoteOptionResultDto(
                optionId = optionId,
                label = option.label!!,
                voteCount = voteCount,
                percentage = if (submissions.isNotEmpty()) voteCount.toDouble() / submissions.size * 100 else 0.0,
                averageRank =
                    if (positions.isNotEmpty()) {
                        positions.map { it[optionId] ?: options.size }.average()
                    } else {
                        null
                    },
            )
        }

    return if (voteType == VoteType.RANKING) {
        results.sortedBy { it.averageRank ?: Double.MAX_VALUE }
    } else {
        results.sortedByDescending { it.voteCount }
    }
}

// Renumbered from 1, because deleting an option leaves a gap that would push a voter's choices past last place
private fun positionsOf(
    entries: List<VoteSubmissionEntries>,
    optionIds: Set<Long>,
): Map<Long, Int> =
    entries
        .filter { it.rank != null && it.optionId in optionIds }
        .sortedBy { it.rank }
        .mapIndexed { index, entry -> entry.optionId!! to index + 1 }
        .toMap()
