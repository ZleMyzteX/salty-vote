package er.codes.saltyvote.vote.service

import er.codes.saltyvote.jooq.enums.VoteType
import er.codes.saltyvote.jooq.tables.pojos.VoteOptions
import er.codes.saltyvote.jooq.tables.pojos.VoteSubmissionEntries
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.util.UUID

class VoteTallyTest {
    private fun options(vararg ids: Long) =
        ids.map { VoteOptions(id = it, voteId = 1, label = "option $it", createdBy = UUID.randomUUID()) }

    // Option ids in the voter's order, best first
    private fun ranking(vararg optionIds: Long) =
        optionIds.mapIndexed { index, optionId -> entry(optionId, rank = index + 1) }

    private fun entry(
        optionId: Long,
        rank: Int? = null,
        selected: Boolean = true,
    ) = VoteSubmissionEntries(submissionId = 1, optionId = optionId, rank = rank, selected = selected)

    private fun averages(
        options: List<VoteOptions>,
        submissions: List<List<VoteSubmissionEntries>>,
    ) = tallyResults(VoteType.RANKING, options, submissions).map { it.optionId to it.averageRank }

    @Test
    fun `an option added late counts as last place for those who did not rank it`() {
        val submissions = listOf(ranking(1, 2), ranking(1, 2), ranking(3, 1, 2))

        // Option 3: (3 + 3 + 1) / 3
        assertEquals(
            listOf(1L to 4.0 / 3, 2L to 7.0 / 3, 3L to 7.0 / 3),
            averages(options(1, 2, 3), submissions),
        )
    }

    @Test
    fun `gaps left by a deleted option are closed`() {
        // Both voters ranked a since deleted option second
        val submissions =
            listOf(
                listOf(entry(1, rank = 1), entry(2, rank = 3)),
                listOf(entry(1, rank = 1), entry(2, rank = 3)),
            )

        assertEquals(listOf(1L to 1.0, 2L to 2.0, 3L to 3.0), averages(options(1, 2, 3), submissions))
    }

    @Test
    fun `there is no average without submissions`() {
        assertEquals(listOf(1L to null, 2L to null), averages(options(1, 2), emptyList()))
    }

    @Test
    fun `simple votes are ordered by selections and have no average rank`() {
        val results =
            tallyResults(
                VoteType.SIMPLE,
                options(1, 2),
                listOf(listOf(entry(1, selected = false), entry(2)), listOf(entry(2))),
            )

        assertEquals(listOf(2L, 1L), results.map { it.optionId })
        assertEquals(listOf(2, 0), results.map { it.voteCount })
        assertEquals(listOf(100.0, 0.0), results.map { it.percentage })
        results.forEach { assertNull(it.averageRank) }
    }
}
