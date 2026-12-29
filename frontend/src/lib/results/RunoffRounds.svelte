<script lang="ts">
	import type { Analysis, RunoffRound } from './analysis';
	import ScoreBar from './ScoreBar.svelte';

	/** One column per round, options in the order in which they lasted. */
	let { analysis }: { analysis: Analysis } = $props();

	const nameOf = (id: number) => analysis.metrics.find((m) => m.optionId === id)?.label ?? '';
	const votesText = (count: number) => `${count} ${count === 1 ? 'vote' : 'votes'}`;

	const rounds = $derived(analysis.runoffRounds);
	const rows = $derived.by(() => {
		const outIn = new Map(rounds.map((r) => [r.eliminatedId, r.round]));
		const last = rounds.at(-1)?.votes;
		return analysis.metrics
			.map((m) => ({ id: m.optionId, label: m.label, outIn: outIn.get(m.optionId) ?? Infinity }))
			.sort((a, b) =>
				a.outIn === b.outIn ? (last?.get(b.id) ?? 0) - (last?.get(a.id) ?? 0) : b.outIn > a.outIn ? 1 : -1
			);
	});

	function describe({ votes, winnerId, eliminatedId }: RunoffRound): string {
		if (winnerId !== undefined) {
			return `${nameOf(winnerId)} has ${votes.get(winnerId)} of ${analysis.voters} votes, more than half, and wins.`;
		}
		const count = votes.get(eliminatedId!)!;
		const tied = [...votes].filter(([id, v]) => v === count && id !== eliminatedId).map(([id]) => nameOf(id));
		const out = `${nameOf(eliminatedId!)} is out with ${votesText(count)}`;
		// Without votes the order in which options go changes nothing
		return tied.length && count > 0
			? `${out}, level with ${new Intl.ListFormat('en').format(tied)}. The one listed first in the results goes.`
			: `${out}.`;
	}
</script>

<ol class="space-y-1.5 text-sm">
	{#each rounds as round}
		<li class="flex gap-3">
			<span class="w-16 shrink-0 font-semibold tabular-nums">Round {round.round}</span>
			<span class="min-w-0 break-words text-muted">{describe(round)}</span>
		</li>
	{/each}
</ol>

<div class="mt-4 overflow-x-auto">
	<table class="w-full text-sm">
		<caption class="sr-only">Votes per round of the instant runoff</caption>
		<thead>
			<tr class="border-b border-line text-left text-xs text-muted">
				<th scope="col" class="sticky left-0 bg-surface py-2 pr-3 font-medium">Votes in round</th>
				{#each rounds as round}<th scope="col" class="min-w-12 py-2 pl-3 font-medium tabular-nums">{round.round}</th>{/each}
			</tr>
		</thead>
		<tbody class="divide-y divide-line">
			{#each rows as row (row.id)}
				<tr>
					<th scope="row" class="sticky left-0 w-2/5 max-w-48 bg-surface py-2.5 pr-3 text-left font-medium break-words">
						<span class="line-clamp-2">{row.label}</span>
					</th>
					{#each rounds as round}
						{@const votes = round.votes.get(row.id)}
						<td class="py-2.5 pl-3 align-top tabular-nums">
							{#if votes === undefined}
								<span class="text-faint">out</span>
							{:else}
								<span class={round.winnerId === row.id ? 'font-semibold' : ''}>{votes}</span>
								<ScoreBar percent={(votes / analysis.voters) * 100} class="mt-1 h-1.5" />
							{/if}
						</td>
					{/each}
				</tr>
			{/each}
		</tbody>
	</table>
</div>
