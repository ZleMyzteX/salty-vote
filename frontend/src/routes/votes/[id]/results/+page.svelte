<script lang="ts">
	import { page } from '$app/stores';
	import { onMount, tick } from 'svelte';
	import { getVoteSubmissionApi, getEnrichedVoteApi, handleApiError } from '$lib/apiHelpers';
	import { listingPictures } from '$lib/listing/listing';
	import ListingCard from '$lib/listing/ListingCard.svelte';
	import ListingStatus from '$lib/listing/ListingStatus.svelte';
	import { dateToIso, toStayDates } from '$lib/listingDates';
	import { travelOrigin } from '$lib/map/location';
	import { rankedOptions } from '$lib/results/analysis';
	import OptionThumb from '$lib/results/OptionThumb.svelte';
	import ResultScore from '$lib/results/ResultScore.svelte';
	import Icon from '$lib/ui/Icon.svelte';
	import PageHeader from '$lib/ui/PageHeader.svelte';
	import StateMessage from '$lib/ui/StateMessage.svelte';
	import type { TravelOriginDto, VoteDetailedResultsDto, VoteOptionResultDto, VoteWithEnrichedAirbnbOptionsDto } from '../../../../generated/models';

	// Get vote ID from URL
	$: voteId = parseInt($page.params.id ?? '0');

	// State
	let results: VoteDetailedResultsDto | null = null;
	let vote: VoteWithEnrichedAirbnbOptionsDto | null = null;
	let origin: TravelOriginDto | null = null;
	let loading = true;
	let error = '';
	let showDetailedResults = false;
	let expanded: number[] = [];

	$: isRanking = results?.voteType === 'RANKING';
	$: vacationDates = toStayDates(dateToIso(vote?.vacationStart), dateToIso(vote?.vacationEnd));
	$: optionIds = (results?.results ?? []).map((r) => r.optionId);
	$: ballots = (results?.individualVoters ?? []).map((voter) => ({
		name: voter.username,
		submittedAt: voter.submittedAt,
		ranked: rankedOptions(voter, optionIds),
		selected: voter.rankings.filter((r) => r.selected).map((r) => r.optionLabel)
	}));
	$: rows = (results?.results ?? []).map((result, _, all) => {
		const rank = all.findIndex((r) => scoreOf(r) === scoreOf(result)) + 1;
		return {
			result,
			rank,
			tied: all.filter((r) => scoreOf(r) === scoreOf(result)).length > 1,
			// Nobody wins a vote in which nothing was picked
			leads: rank === 1 && scoreOf(result) !== 0,
			option: vote?.options.find((o) => o.id === result.optionId),
			placements: isRanking
				? ['first', 'second', 'third'].map((place, index) => ({
						place,
						names: ballots.filter((b) => b.ranked[index] === result.optionId).map((b) => b.name)
					}))
				: []
		};
	});
	$: gallery = listingPictures(rows.flatMap((row) => row.option ?? []));

	function scoreOf(result: VoteOptionResultDto): number {
		return result.averageRank ?? result.voteCount;
	}

	onMount(() => {
		loadResults();
		travelOrigin().then((o) => (origin = o)).catch(() => {});
	});

	async function loadResults() {
		loading = true;
		error = '';

		try {
			const submissionApi = getVoteSubmissionApi();
			const enrichedVoteApi = getEnrichedVoteApi();

			// Load both results and vote details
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

	async function toggleOption(optionId: number) {
		expanded = expanded.includes(optionId) ? expanded.filter((id) => id !== optionId) : [...expanded, optionId];
		// The row is replaced by the card and back, so focus has to follow
		await tick();
		document.getElementById(`toggle-${optionId}`)?.focus({ preventScroll: true });
	}

	function formatSubmitted(date: Date): string {
		return date.toLocaleString('en-GB', { day: 'numeric', month: 'short', year: 'numeric', hour: '2-digit', minute: '2-digit' });
	}
</script>

<div class="page">
	<PageHeader title="Results" subtitle={results?.title} back={{ href: `/votes/${voteId}`, label: 'Back to vote' }}>
		{#snippet meta()}
			{#if results}
				<Icon name="users" />
				{results.totalSubmissions}
				{results.totalSubmissions === 1 ? 'person' : 'people'} voted
			{/if}
		{/snippet}
		{#snippet actions()}
			{#if results}
				{#if isRanking}
					<a href="/votes/{voteId}/analysis" class="btn btn-secondary"><Icon name="chart" /> Analysis</a>
				{/if}
				<button type="button" on:click={loadResults} disabled={loading} class="btn btn-quiet">
					<Icon name="refresh" />
					{loading ? 'Reloading…' : 'Reload'}
				</button>
			{/if}
		{/snippet}
	</PageHeader>

	{#if error && results}
		<div class="note note-bad mb-6" role="alert">Could not reload, these are the previous results. {error}</div>
	{/if}

	{#if !results}
		{#if loading}
			<StateMessage kind="loading" title="Loading results" />
		{:else}
			<StateMessage kind="error" title="The results could not be loaded" text={error}>
				<button type="button" on:click={loadResults} class="btn btn-secondary">Try again</button>
			</StateMessage>
		{/if}
	{:else if results.totalSubmissions === 0}
		<StateMessage kind="empty" title="No votes yet" text="The results appear once someone has voted." />
	{:else}
		{#if isRanking}
			<p class="mb-4 text-sm text-muted">
				Ordered by average rank, where 1 is best. An option added after someone voted counts as their last place.
			</p>
		{/if}

		<ol class="space-y-3">
			{#each rows as { result, rank, tied, leads, option, placements } (result.optionId)}
				{@const open = expanded.includes(result.optionId)}
				<li>
					{#if option && (leads || open)}
						<ListingCard {option} {gallery} originName={origin?.name} {vacationDates}>
							{#snippet overlay()}
								<span class="flex items-center gap-1.5 rounded-full bg-canvas/90 px-3 py-1.5 text-sm font-semibold">
									{#if leads}<Icon name="trophy" />{tied ? 'Tied for first' : 'First'}{:else}{tied ? 'Tied ' : ''}#{rank}{/if}
								</span>
							{/snippet}
							{#snippet actions()}
								{#if !leads}
									<button
										type="button"
										id="toggle-{result.optionId}"
										aria-expanded="true"
										aria-label="Hide details of {result.label}"
										class="btn btn-quiet"
										on:click={() => toggleOption(result.optionId)}
									>
										Hide <Icon name="chevron-up" />
									</button>
								{/if}
							{/snippet}
							<ResultScore {result} {placements} optionCount={rows.length} voters={results?.totalSubmissions ?? 0} />
						</ListingCard>
					{:else}
						<article class="card grid gap-x-6 gap-y-3 p-4 md:grid-cols-[1fr_16rem_auto] md:items-center">
							<div class="flex min-w-0 items-start gap-3 md:items-center">
								<span class="w-7 shrink-0 text-center font-display text-xl font-semibold tabular-nums">
									<span class="sr-only">Rank </span>{rank}
									{#if tied}<span class="block font-sans text-xs font-normal text-muted">tied</span>{/if}
								</span>
								<OptionThumb {option} {gallery} class="h-16 w-22" />
								<div class="min-w-0">
									<h3 class="text-lg leading-snug font-semibold break-words">{result.label}</h3>
									<ListingStatus availability={option?.availability} link={option?.data?.airbnbLink} compact />
								</div>
							</div>
							<ResultScore {result} {placements} optionCount={rows.length} voters={results?.totalSubmissions ?? 0} />
							{#if option}
								<button
									type="button"
									id="toggle-{result.optionId}"
									aria-expanded="false"
									aria-label="Show details of {result.label}"
									class="btn btn-quiet -my-1 justify-self-start max-md:-mt-3 max-md:-ml-4 md:-mr-2"
									on:click={() => toggleOption(result.optionId)}
								>
									Details <Icon name="chevron-down" />
								</button>
							{/if}
						</article>
					{/if}
				</li>
			{/each}
		</ol>

		<section class="mt-8">
			<button
				type="button"
				class="btn btn-secondary"
				aria-expanded={showDetailedResults}
				on:click={() => (showDetailedResults = !showDetailedResults)}
			>
				{showDetailedResults ? 'Hide individual votes' : 'Show individual votes'}
				<Icon name={showDetailedResults ? 'chevron-up' : 'chevron-down'} />
			</button>

			{#if showDetailedResults}
				<h2 class="section-title mt-6 mb-4">Individual votes</h2>
				{#if ballots.length === 0}
					<p class="text-sm text-muted">No individual votes are available yet.</p>
				{:else}
					<ul class="grid items-start gap-3 sm:grid-cols-2 lg:grid-cols-3">
						{#each ballots as ballot}
							<li class="card min-w-0 p-4 text-sm">
								<h3 class="truncate text-base font-semibold">{ballot.name}</h3>
								<p class="text-xs text-muted">{formatSubmitted(ballot.submittedAt)}</p>
								{#if isRanking}
									<ol class="mt-3 space-y-1.5">
										{#each ballot.ranked as optionId, index}
											<li class="flex gap-2.5">
												<span class="w-4 shrink-0 text-right text-muted tabular-nums">{index + 1}</span>
												<span class="min-w-0 break-words">{results.results.find((r) => r.optionId === optionId)?.label}</span>
											</li>
										{/each}
									</ol>
								{:else if ballot.selected.length > 0}
									<ul class="mt-3 space-y-1.5">
										{#each ballot.selected as label}
											<li class="flex gap-2.5">
												<span class="mt-0.5 text-muted"><Icon name="check" /></span>
												<span class="min-w-0 break-words">{label}</span>
											</li>
										{/each}
									</ul>
								{:else}
									<p class="mt-3 text-muted">Nothing picked</p>
								{/if}
							</li>
						{/each}
					</ul>
				{/if}
			{/if}
		</section>
	{/if}
</div>
