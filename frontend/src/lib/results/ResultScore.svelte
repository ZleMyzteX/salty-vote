<script lang="ts">
	import type { VoteOptionResultDto } from '../../generated/models';
	import Tooltip from '$lib/ui/Tooltip.svelte';
	import ScoreBar from './ScoreBar.svelte';

	/** Score of one option: average rank in ranking votes, votes and their share otherwise. */
	let {
		result,
		optionCount,
		voters,
		placements = []
	}: {
		result: VoteOptionResultDto;
		optionCount: number;
		voters: number;
		/** Who ranked it first, second and third */
		placements?: { place: string; names: string[] }[];
	} = $props();

	const rank = $derived(result.averageRank);
	// Same as the average satisfaction of the analysis. The share of voters would be 100% for nearly every option.
	const percent = $derived(rank === undefined ? result.percentage : ((optionCount + 1 - rank) / optionCount) * 100);
	const given = $derived(placements.filter((p) => p.names.length > 0));
</script>

<div class="min-w-0">
	<p class="flex flex-wrap items-baseline gap-x-2 tabular-nums">
		{#if rank !== undefined}
			<span class="font-display text-2xl font-semibold">{rank.toFixed(2)}</span>
			<span class="text-sm text-muted">average rank</span>
			{#if result.voteCount < voters}
				<span class="text-sm text-muted">· ranked by {result.voteCount} of {voters}</span>
			{/if}
		{:else}
			<span class="font-display text-2xl font-semibold">{result.voteCount}</span>
			<span class="text-sm text-muted">{result.voteCount === 1 ? 'vote' : 'votes'} · {result.percentage.toFixed(1)}%</span>
		{/if}
	</p>
	<ScoreBar {percent} class="mt-1.5 h-2" />
	{#if given.length > 0}
		<div class="mt-1 flex flex-wrap gap-x-2">
			{#each given as { place, names }}
				<Tooltip class="flex min-h-11 items-center">
					<span class="badge tabular-nums">{names.length}× {place}</span>
					{#snippet content()}
						<span class="font-semibold">Ranked {place} by</span>
						{#each names as name}<span class="block">{name}</span>{/each}
					{/snippet}
				</Tooltip>
			{/each}
		</div>
	{/if}
</div>
