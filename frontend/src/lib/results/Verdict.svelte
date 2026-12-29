<script lang="ts">
	import type { Listing } from '$lib/listing/listing';
	import ListingPhoto from '$lib/listing/ListingPhoto.svelte';
	import ListingPrice from '$lib/listing/ListingPrice.svelte';
	import ListingStatus from '$lib/listing/ListingStatus.svelte';
	import type { LightboxPicture } from '$lib/ui/pictureViewer.svelte';
	import type { Analysis } from './analysis';
	import OptionThumb from './OptionThumb.svelte';

	/** Which option wins, and whether the three methods agree on it. */
	let { analysis, options, gallery }: { analysis: Analysis; options: Listing[]; gallery: LightboxPicture[] } = $props();

	interface Method {
		name: string;
		/** One winner, several on a tie, none when the method has no answer */
		winners: number[];
		detail: string;
		/** The winner owes the win to the order in which tied options went out */
		tieBreak?: boolean;
	}

	const nameOf = (id: number) => analysis.metrics.find((m) => m.optionId === id)?.label ?? '';
	const optionOf = (id: number) => options.find((o) => o.id === id);
	const list = (names: string[]) => new Intl.ListFormat('en').format(names);

	const methods = $derived.by((): Method[] => {
		const { borda, condorcet, condorcetWinner, runoffWinner, runoffCandidates } = analysis;
		const rivals = borda.length - 1;
		const spoilers = runoffCandidates.filter((id) => id !== runoffWinner?.optionId);
		const topBorda = borda.filter((o) => o.score === borda[0].score);
		const topDuels = condorcet.filter((o) => o.score === condorcet[0].score);
		return [
			{
				name: 'Borda count',
				winners: topBorda.map((o) => o.optionId),
				detail: `${borda[0].score} ${borda[0].score === 1 ? 'point' : 'points'}${topBorda.length > 1 ? ' each' : borda[1] ? `, next is ${borda[1].score}` : ''}`
			},
			{
				name: 'Condorcet',
				winners: condorcetWinner ? [condorcetWinner.optionId] : [],
				detail: condorcetWinner
					? `Wins ${condorcetWinner.score} of ${rivals} head-to-head matchups`
					: condorcet[0].score === 0
						? 'No option wins a head-to-head matchup'
						: `No option beats all others. Most wins: ${list(topDuels.map((o) => o.label))}, ${condorcet[0].score} of ${rivals}`
			},
			{
				name: 'Instant runoff',
				winners: runoffWinner ? [runoffWinner.optionId] : [],
				detail: !runoffWinner
					? 'No winner within 20 rounds'
					: spoilers.length
						? `${runoffWinner.details}. This took a tie-break: ${new Intl.ListFormat('en', { type: 'disjunction' }).format(spoilers.map(nameOf))} could have won too.`
						: runoffWinner.details,
				tieBreak: spoilers.length > 0
			}
		];
	});

	const verdict = $derived.by((): { title: string; text: string; winnerId?: number } => {
		const sentence = (name: string) => name.replace('Instant', 'instant');
		if (analysis.metrics.length === 1) {
			return { title: nameOf(analysis.metrics[0].optionId), text: 'The only option, so there is nothing to compare.', winnerId: analysis.metrics[0].optionId };
		}
		const decided = methods.filter((m) => m.winners.length === 1 && !m.tieBreak);
		const picks = [...new Set(decided.map((m) => m.winners[0]))];
		if (picks.length > 1) {
			return {
				title: 'The methods disagree',
				text: picks
					.map((id) => `${nameOf(id)} wins by ${list(decided.filter((m) => m.winners[0] === id).map((m) => sentence(m.name)))}`)
					.join('. ') + '.'
			};
		}
		if (decided.length === 3) return { title: nameOf(picks[0]), text: 'Wins by all three methods.', winnerId: picks[0] };
		if (decided.length === 2) {
			const open = methods.find((m) => !decided.includes(m))!;
			const text = !open.tieBreak
				? `Wins by two of the three methods. ${open.name} has no single winner.`
				: open.winners[0] === picks[0]
					? `Wins by all three methods, but ${sentence(open.name)} took a tie-break.`
					: `Wins by two of the three methods. ${open.name} picks another one, but only by a tie-break.`;
			return { title: nameOf(picks[0]), text, winnerId: picks[0] };
		}
		return {
			title: 'No clear winner',
			text: decided.length ? `Only one method, ${decided[0].name}, has a clear winner: ${nameOf(picks[0])}.` : 'None of the three methods has a clear winner.'
		};
	});

	const winner = $derived(verdict.winnerId === undefined ? undefined : optionOf(verdict.winnerId));
</script>

<section class="card overflow-hidden md:grid {winner ? 'md:grid-cols-[2fr_3fr]' : ''}" aria-label="Verdict">
	{#if winner}
		<div class="{winner.externalData?.hasPictureDownloaded ? 'aspect-[2/1]' : 'h-24'} relative md:aspect-auto md:h-auto md:min-h-72">
			<div class="absolute inset-0"><ListingPhoto option={winner} {gallery} /></div>
		</div>
	{/if}
	<div class="min-w-0 p-4 sm:p-6">
		<h2 class="text-2xl leading-tight font-bold break-words sm:text-3xl">{verdict.title}</h2>
		<p class="mt-2">{verdict.text}</p>
		{#if winner}
			<div class="mt-1 empty:hidden"><ListingStatus availability={winner.availability} link={winner.data?.airbnbLink} /></div>
			<div class="mt-1 text-sm text-muted empty:hidden"><ListingPrice option={winner} /></div>
		{/if}

		{#if analysis.metrics.length > 1}
			<dl class="mt-5 divide-y divide-line border-t border-line">
				{#each methods as method}
					<div class="gap-4 py-3 last:pb-0 sm:grid sm:grid-cols-[8rem_1fr]">
						<dt class="text-sm text-muted">{method.name}</dt>
						<dd class="mt-1 flex min-w-0 items-center gap-3 sm:mt-0">
							{#if !winner && method.winners.length === 1}
								<OptionThumb option={optionOf(method.winners[0])} {gallery} class="h-14 w-20" />
							{/if}
							<div class="min-w-0">
								<p class="font-semibold break-words">
									{#if method.winners.length > 1}
										Tie: {list(method.winners.map(nameOf))}
									{:else}
										{method.winners.length ? nameOf(method.winners[0]) : 'No winner'}
									{/if}
								</p>
								<p class="text-sm text-muted tabular-nums">{method.detail}</p>
							</div>
						</dd>
					</div>
				{/each}
			</dl>
		{/if}
	</div>
</section>
