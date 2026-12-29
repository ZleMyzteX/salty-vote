<script lang="ts">
	import { page } from '$app/stores';
	import { onMount } from 'svelte';
	import { getVoteSubmissionApi, getEnrichedVoteApi, handleApiError } from '$lib/apiHelpers';
	import { listingPictures } from '$lib/listing/listing';
	import { analyse } from '$lib/results/analysis';
	import CompareOptions from '$lib/results/CompareOptions.svelte';
	import HeadToHead from '$lib/results/HeadToHead.svelte';
	import RunoffRounds from '$lib/results/RunoffRounds.svelte';
	import Verdict from '$lib/results/Verdict.svelte';
	import Icon from '$lib/ui/Icon.svelte';
	import PageHeader from '$lib/ui/PageHeader.svelte';
	import StateMessage from '$lib/ui/StateMessage.svelte';
	import type { VoteDetailedResultsDto, VoteWithEnrichedAirbnbOptionsDto } from '../../../../generated/models';

	// Get vote ID from URL
	$: voteId = parseInt($page.params.id ?? '0');

	// State
	let results: VoteDetailedResultsDto | null = null;
	let vote: VoteWithEnrichedAirbnbOptionsDto | null = null;
	let loading = true;
	let error = '';

	$: isRanking = results?.voteType === 'RANKING';
	$: analysis = results ? analyse(results) : null;
	$: options = vote?.options ?? [];
	$: gallery = listingPictures(
		(analysis?.metrics ?? []).flatMap((m) => options.find((o) => o.id === m.optionId) ?? [])
	);

	onMount(() => {
		loadResults();
	});

	async function loadResults() {
		loading = true;
		error = '';

		try {
			const submissionApi = getVoteSubmissionApi();
			const enrichedVoteApi = getEnrichedVoteApi();

			[results, vote] = await Promise.all([
				submissionApi.getDetailedVoteResults({ voteId }),
				enrichedVoteApi.getEnrichedAirbnbVote({ voteId })
			]);
		} catch (err) {
			error = await handleApiError(err);
		} finally {
			loading = false;
		}
	}
</script>

<div class="page">
	<PageHeader title="Analysis" subtitle={results?.title} back={{ href: `/votes/${voteId}`, label: 'Back to vote' }}>
		{#snippet meta()}
			{#if results && isRanking}
				<Icon name="users" />
				{results.totalSubmissions}
				{results.totalSubmissions === 1 ? 'person' : 'people'} voted
			{/if}
		{/snippet}
		{#snippet actions()}
			{#if results}
				<a href="/votes/{voteId}/results" class="btn btn-secondary">Results</a>
				{#if isRanking}
					<button type="button" on:click={loadResults} disabled={loading} class="btn btn-quiet">
						<Icon name="refresh" />
						{loading ? 'Reloading…' : 'Reload'}
					</button>
				{/if}
			{/if}
		{/snippet}
	</PageHeader>

	{#if error && results}
		<div class="note note-bad mb-6" role="alert">Could not reload, these are the previous numbers. {error}</div>
	{/if}

	{#if !results}
		{#if loading}
			<StateMessage kind="loading" title="Loading analysis" />
		{:else}
			<StateMessage kind="error" title="The analysis could not be loaded" text={error}>
				<button type="button" on:click={loadResults} class="btn btn-secondary">Try again</button>
			</StateMessage>
		{/if}
	{:else if !isRanking}
		<StateMessage
			kind="empty"
			title="No analysis for this vote"
			text="Statistical analysis is only available for ranking votes."
		/>
	{:else if !analysis}
		<StateMessage kind="empty" title="No votes yet" text="The analysis appears once someone has voted." />
	{:else}
		<div class="space-y-10">
			<Verdict {analysis} {options} {gallery} />

			{#if analysis.metrics.length > 1}
				<section>
					<h2 class="section-title">How the options compare</h2>
					<p class="mt-1 mb-4 text-sm text-muted">
						Best average satisfaction first. Total prices and descriptions are in the
						<a href="/votes/{voteId}/results" class="link">results</a>.
					</p>
					<CompareOptions {analysis} {options} {gallery} />
				</section>

				<section>
					<h2 class="section-title mb-4">How the methods got there</h2>
					<div class="grid items-start gap-4 lg:grid-cols-2">
						<div class="card min-w-0 p-4 sm:p-5">
							<h3 class="mb-3 text-lg font-semibold">Head-to-head (Condorcet)</h3>
							<HeadToHead {analysis} />
						</div>
						<div class="card min-w-0 p-4 sm:p-5">
							<h3 class="mb-3 text-lg font-semibold">Instant runoff, round by round</h3>
							<RunoffRounds {analysis} />
						</div>
					</div>
				</section>
			{/if}

			<section>
				<h2 class="section-title mb-4">What the methods mean</h2>
				<div class="card divide-y divide-line px-4 text-sm text-muted sm:px-5">
					<details class="group">
						<summary class="flex min-h-12 cursor-pointer list-none items-center justify-between gap-3 font-medium text-ink">
							Borda count
							<Icon name="chevron-down" class="size-4 transition-transform group-open:rotate-180" />
						</summary>
						<p class="max-w-prose pb-4">
							Every place on a ballot is worth points, first place the most. The highest total wins. Good for
							measuring overall preference. Average satisfaction puts the options in the same order.
						</p>
					</details>
					<details class="group">
						<summary class="flex min-h-12 cursor-pointer list-none items-center justify-between gap-3 font-medium text-ink">
							Condorcet
							<Icon name="chevron-down" class="size-4 transition-transform group-open:rotate-180" />
						</summary>
						<p class="max-w-prose pb-4">
							Compares each option with every other one, two at a time. The winner is the option that beats all others,
							which not every vote has. Best for finding a consensus.
						</p>
					</details>
					<details class="group">
						<summary class="flex min-h-12 cursor-pointer list-none items-center justify-between gap-3 font-medium text-ink">
							Instant runoff (ranked choice)
							<Icon name="chevron-down" class="size-4 transition-transform group-open:rotate-180" />
						</summary>
						<p class="max-w-prose pb-4">
							Counts first choices only. The option with the fewest goes out, and its votes move to the next choice on
							those ballots, until one option has more than half of the votes or is the last one left.
						</p>
					</details>
					<details class="group">
						<summary class="flex min-h-12 cursor-pointer list-none items-center justify-between gap-3 font-medium text-ink">
							The numbers in the comparison
							<Icon name="chevron-down" class="size-4 transition-transform group-open:rotate-180" />
						</summary>
						<ul class="max-w-prose space-y-1.5 pb-4">
							<li><strong class="font-medium text-ink">Average satisfaction:</strong> how well the option is ranked on average, as a percentage</li>
							<li><strong class="font-medium text-ink">First choice:</strong> share of people who ranked it first</li>
							<li><strong class="font-medium text-ink">Top 3 and bottom 3:</strong> share of people who ranked it among their first or last three</li>
							<li><strong class="font-medium text-ink">Approval:</strong> share of people who ranked it in the top half</li>
							<li><strong class="font-medium text-ink">Head-to-head:</strong> number of other options it beats</li>
						</ul>
					</details>
					<details class="group">
						<summary class="flex min-h-12 cursor-pointer list-none items-center justify-between gap-3 font-medium text-ink">
							Options added after someone voted
							<Icon name="chevron-down" class="size-4 transition-transform group-open:rotate-180" />
						</summary>
						<p class="max-w-prose pb-4">
							They count as that person's last place. Instant runoff is the exception: that person's vote never moves to
							them.
						</p>
					</details>
				</div>
			</section>
		</div>
	{/if}
</div>
