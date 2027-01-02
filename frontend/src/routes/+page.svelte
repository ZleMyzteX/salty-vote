<script lang="ts">
	import { onMount } from 'svelte';
	import { getEnrichedVoteApi, getVoteApi, getVoteSubmissionApi, handleApiError } from '$lib/apiHelpers';
	import { savedPicture } from '$lib/listing/listing';
	import ListingPhoto from '$lib/listing/ListingPhoto.svelte';
	import { dateToIso, formatDateRange, toStayDates } from '$lib/listingDates';
	import Icon from '$lib/ui/Icon.svelte';
	import StateMessage from '$lib/ui/StateMessage.svelte';
	import type { VoteListWithRelationshipDto, VoteWithEnrichedAirbnbOptionsDto } from '../generated/models';
	import { ResponseError } from '../generated/runtime';

	const FINISHED_KEY = 'finishedVotes';

	let votes: VoteListWithRelationshipDto[] = [];
	let loading = true;
	let error = '';

	// By vote id. No entry: not loaded yet; null: could not be loaded
	let details: Record<number, VoteWithEnrichedAirbnbOptionsDto | null> = {};
	let voted: Record<number, boolean | null> = {};
	let finishedIds: number[] = [];

	$: open = votes.filter((vote) => !finishedIds.includes(vote.id));
	$: finished = votes.filter((vote) => finishedIds.includes(vote.id));
	// Two and four fill rows of two, three fill one row
	$: columns =
		open.length === 1
			? ''
			: open.length === 3
				? 'lg:grid-cols-3'
				: open.length > 4
					? 'md:grid-cols-2 lg:grid-cols-3'
					: 'md:grid-cols-2';

	onMount(loadVotes);

	async function loadVotes() {
		loading = true;
		error = '';

		try {
			votes = await getVoteApi().getAllVotesWithRelationship();
			finishedIds = rememberedFinished();
			loadDetails(votes);
		} catch (err) {
			error = await handleApiError(err);
		} finally {
			loading = false;
		}
	}

	async function loadDetails(votes: VoteListWithRelationshipDto[]) {
		votes.forEach((vote) => loadVoted(vote.id));
		await Promise.all(votes.map((vote) => loadDetail(vote.id)));
		// All at once, so the page is rearranged at most one time
		finishedIds = votes.map((vote) => vote.id).filter((id) => details[id]?.done ?? finishedIds.includes(id));
		try {
			localStorage.setItem(FINISHED_KEY, JSON.stringify(finishedIds));
		} catch {
			// Only saves the next visit from rearranging
		}
	}

	async function loadDetail(voteId: number) {
		let detail: VoteWithEnrichedAirbnbOptionsDto | null = null;
		try {
			detail = await getEnrichedVoteApi().getEnrichedAirbnbVote({ voteId });
		} catch {
			// The vote is usable without its details
		}
		details = { ...details, [voteId]: detail };
	}

	async function loadVoted(voteId: number) {
		let result: boolean | null = null;
		try {
			await getVoteSubmissionApi().getMySubmission({ voteId });
			result = true;
		} catch (err) {
			if (err instanceof ResponseError && err.response.status === 404) result = false;
		}
		voted = { ...voted, [voteId]: result };
	}

	/** The list does not say which votes are finished, so the last known state avoids showing them as open first. */
	function rememberedFinished(): number[] {
		try {
			const ids = JSON.parse(localStorage.getItem(FINISHED_KEY) ?? '[]');
			return Array.isArray(ids) ? ids : [];
		} catch {
			return [];
		}
	}

	function photosOf(detail: VoteWithEnrichedAirbnbOptionsDto | null | undefined, max: number) {
		return (detail?.options ?? []).filter((option) => savedPicture(option)).slice(0, max);
	}

	function datesOf(detail: VoteWithEnrichedAirbnbOptionsDto | null | undefined): string | null {
		const stay = toStayDates(dateToIso(detail?.vacationStart), dateToIso(detail?.vacationEnd));
		return stay && formatDateRange(stay);
	}

	function optionCount(detail: VoteWithEnrichedAirbnbOptionsDto): string {
		const count = detail.options.length;
		return count === 0 ? 'No options yet' : `${count} ${count === 1 ? 'option' : 'options'}`;
	}
</script>

{#snippet roles(vote: VoteListWithRelationshipDto)}
	{#if vote.isCreator}<span class="badge">Creator</span>{/if}
	{#if vote.isCollaborator}<span class="badge">Collaborator</span>{/if}
{/snippet}

{#snippet facts(detail: VoteWithEnrichedAirbnbOptionsDto | null | undefined)}
	{@const dates = datesOf(detail)}
	{#if dates}<span class="inline-flex items-center gap-1.5"><Icon name="calendar" /> {dates}</span>{/if}
	{#if detail}<span class="inline-flex items-center gap-1.5"><Icon name="image" /> {optionCount(detail)}</span>{/if}
{/snippet}

<!-- One card for every number of votes: photos on top when narrow, beside the text when it has the page to itself -->
{#snippet openVote(vote: VoteListWithRelationshipDto)}
	{@const detail = details[vote.id]}
	{@const photos = photosOf(detail, 4)}
	<article class="card @container overflow-hidden">
		<div class="flex h-full flex-col @2xl:grid @2xl:min-h-96 @2xl:grid-cols-2 @4xl:min-h-[30rem] @4xl:grid-cols-[3fr_2fr]">
			<a
				href="/vote/{vote.id}"
				tabindex="-1"
				aria-hidden="true"
				class="relative block aspect-[3/2] shrink-0 bg-raised @2xl:aspect-auto {detail === undefined ? 'animate-pulse' : ''}"
			>
				{#if photos.length > 0}
					<div
						class="absolute inset-0 grid gap-0.5 bg-surface {photos.length === 1 ? '' : 'grid-cols-[2fr_1fr]'} {['', '', 'grid-rows-2', 'grid-rows-3'][
							photos.length - 1
						]}"
					>
						{#each photos as option, i (option.id)}
							<div class="min-h-0 min-w-0 {i === 0 ? ['', '', 'row-span-2', 'row-span-3'][photos.length - 1] : ''}">
								<ListingPhoto {option} zoom={false} />
							</div>
						{/each}
					</div>
				{:else if detail !== undefined}
					<span class="absolute inset-0 flex flex-col items-center justify-center gap-2 text-sm text-faint">
						<Icon name="image" class="size-8" />
						{#if detail}No photos yet{/if}
					</span>
				{/if}
			</a>

			<div class="flex min-w-0 flex-1 flex-col p-4 @lg:p-6 @4xl:p-8">
				<div class="flex min-h-6 flex-wrap items-center gap-2">
					{@render roles(vote)}
					{#if voted[vote.id] === true}
						<span class="badge badge-good"><Icon name="check" class="size-3.5" /> You voted</span>
					{:else if voted[vote.id] === false}
						<span class="badge badge-accent">Not voted yet</span>
					{/if}
				</div>
				<h2 class="mt-3 text-2xl leading-tight font-bold tracking-tight break-words @4xl:text-5xl @4xl:leading-[1.05]">{vote.title}</h2>
				{#if vote.description}
					<p class="mt-2 line-clamp-3 break-words whitespace-pre-line text-muted @2xl:line-clamp-6 @4xl:mt-4">{vote.description}</p>
				{/if}
				<div class="mt-4 flex min-h-6 flex-wrap gap-x-5 gap-y-1.5 text-sm text-muted">{@render facts(detail)}</div>

				<div class="mt-auto flex flex-col gap-2 pt-6 @md:flex-row @2xl:flex-col">
					<a href="/vote/{vote.id}" class="btn btn-primary flex-1 @2xl:min-h-13 @2xl:text-base">
						{voted[vote.id] ? 'Change your vote' : 'Vote'}
					</a>
					<a href="/votes/{vote.id}" class="btn btn-secondary flex-1 @2xl:min-h-13 @2xl:text-base">
						{detail && !detail.canAddOptions ? 'View options' : 'View or add options'}
					</a>
				</div>
			</div>
		</div>
	</article>
{/snippet}

{#snippet finishedVote(vote: VoteListWithRelationshipDto)}
	{@const detail = details[vote.id]}
	{@const [photo] = photosOf(detail, 1)}
	<li class="flex flex-col gap-3 py-4 md:flex-row md:items-center md:justify-between md:gap-6">
		<div class="flex min-w-0 items-center gap-4">
			<div class="h-16 w-24 shrink-0 overflow-hidden rounded-xl bg-raised">
				{#if photo}<ListingPhoto option={photo} zoom={false} />{/if}
			</div>
			<div class="min-w-0">
				<h3 class="text-lg leading-snug font-semibold break-words">{vote.title}</h3>
				<div class="mt-1 flex min-h-6 flex-wrap items-center gap-x-4 gap-y-1 text-sm text-muted">
					{@render facts(detail)}
					{@render roles(vote)}
				</div>
			</div>
		</div>
		<div class="flex shrink-0 flex-wrap gap-2">
			<a href="/votes/{vote.id}/results" class="btn btn-secondary"><Icon name="trophy" /> Results</a>
			<a href="/votes/{vote.id}" class="btn btn-quiet">Options</a>
			<a href="/vote/{vote.id}" class="btn btn-quiet">{voted[vote.id] ? 'Your vote' : 'Ballot'}</a>
		</div>
	</li>
{/snippet}

<div class="page">
	<h1 class="sr-only">Votes</h1>

	{#if loading}
		<StateMessage kind="loading" title="Loading votes" />
	{:else if error}
		<StateMessage kind="error" title="The votes could not be loaded" text={error}>
			<button type="button" on:click={loadVotes} class="btn btn-secondary"><Icon name="refresh" /> Try again</button>
		</StateMessage>
	{:else if votes.length === 0}
		<!-- TODO: Create disabled, except here -->
		<StateMessage kind="empty" title="No votes yet" text="Create a vote and add the first places to stay.">
			<a href="/create-vote" class="btn btn-primary"><Icon name="plus" /> Create a vote</a>
		</StateMessage>
	{:else}
		{#if open.length > 0}
			<div class="grid gap-4 sm:gap-6 {columns}">
				{#each open as vote (vote.id)}{@render openVote(vote)}{/each}
			</div>
		{:else}
			<p class="text-muted">No open votes right now.</p>
		{/if}

		{#if finished.length > 0}
			<section class={open.length > 0 ? 'mt-12' : 'mt-6'}>
				<h2 class="section-title">Finished votes</h2>
				<ul class="mt-2 divide-y divide-line">
					{#each finished as vote (vote.id)}{@render finishedVote(vote)}{/each}
				</ul>
			</section>
		{/if}
	{/if}
</div>
