<script lang="ts">
	import { onMount } from 'svelte';
	import { getLocationApi, handleApiError } from '$lib/apiHelpers';
	import ListingMap from '$lib/map/ListingMap.svelte';
	import { travelOrigin } from '$lib/map/location';
	import { optionMarker } from '$lib/map/markers';
	import TravelChip from '$lib/map/TravelChip.svelte';
	import { compareByDistance, DRIVE_BAND_COLOURS, DRIVE_BAND_LABELS, type DriveBand } from '$lib/map/travel';
	import type { MapOptionDto, TravelOriginDto } from '../../generated/models';

	let options: MapOptionDto[] = [];
	let origin: TravelOriginDto | null = null;
	let loading = true;
	let error = '';

	let voteFilter: number | 'all' = 'all';
	let hideFinished = true;
	let selectedId: number | null = null;

	onMount(async () => {
		try {
			[options, origin] = await Promise.all([getLocationApi().getMapOptions(), travelOrigin()]);
		} catch (err) {
			error = await handleApiError(err);
		} finally {
			loading = false;
		}
	});

	$: votes = [...new Map(options.map((o) => [o.voteId, { id: o.voteId, title: o.voteTitle, done: o.done }])).values()];
	$: shown = options
		.filter((o) => (hideFinished ? !o.done : true))
		.filter((o) => voteFilter === 'all' || o.voteId === voteFilter)
		.sort(compareByDistance);
	$: originName = origin?.name ?? 'the start';
	$: markers = shown.map((o) =>
		optionMarker({ id: o.optionId, label: `${o.label} (${o.voteTitle})`, location: o.location }, originName)
	);
	const bands = Object.keys(DRIVE_BAND_COLOURS) as DriveBand[];

	function select(id: number) {
		selectedId = id;
		document.getElementById(`map-option-${id}`)?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
	}
</script>

<div class="min-h-screen bg-gradient-to-br from-gray-900 via-gray-800 to-gray-900 py-8">
	<div class="mx-auto max-w-6xl px-4">
		<div class="mb-6 flex items-center justify-between gap-4">
			<h1 class="bg-gradient-to-r from-blue-400 to-purple-500 bg-clip-text text-3xl font-extrabold text-transparent">
				All listings on the map
			</h1>
			<a
				href="/"
				class="rounded-xl border-2 border-gray-600 bg-gray-800/50 px-4 py-2 text-sm font-semibold text-white hover:border-gray-500"
			>
				← Back
			</a>
		</div>

		{#if loading}
			<p class="py-20 text-center text-gray-300">Loading map…</p>
		{:else if error}
			<div class="rounded-2xl border-2 border-red-800 bg-red-900/30 p-6 text-center text-red-400">{error}</div>
		{:else}
			<div class="mb-4 flex flex-wrap items-center gap-4 text-sm text-gray-300">
				<label class="flex items-center gap-2">
					Vote
					<select
						bind:value={voteFilter}
						class="rounded-lg border border-gray-600 bg-gray-700 px-3 py-1.5 text-white"
					>
						<option value="all">All votes</option>
						{#each votes.filter((v) => !hideFinished || !v.done) as vote (vote.id)}
							<option value={vote.id}>{vote.title}</option>
						{/each}
					</select>
				</label>
				<label class="flex cursor-pointer items-center gap-2">
					<input type="checkbox" bind:checked={hideFinished} class="h-4 w-4 rounded border-gray-600 bg-gray-700" />
					Hide finished votes
				</label>
			</div>

			<ListingMap {markers} {origin} {selectedId} onSelect={select} ariaLabel="Map of all listings of all votes" />
			<div class="mt-2 flex flex-wrap gap-3 text-xs text-gray-400">
				<span>🏠 {originName}</span>
				{#each bands as band}
					<span class="flex items-center gap-1">
						<span class="inline-block h-3 w-3 rounded-full" style="background: {DRIVE_BAND_COLOURS[band]}"></span>
						{DRIVE_BAND_LABELS[band]}
					</span>
				{/each}
			</div>

			<ul class="mt-6 space-y-2">
				{#each shown as option (option.optionId)}
					<li
						id="map-option-{option.optionId}"
						class="flex flex-wrap items-center justify-between gap-2 rounded-xl border-2 bg-gray-800/60 px-4 py-3 text-sm text-gray-200 {selectedId === option.optionId ? 'border-blue-400' : 'border-gray-700'}"
					>
						<div class="min-w-0">
							<p class="font-semibold text-white">{option.label}</p>
							<a href="/votes/{option.voteId}" class="text-xs text-blue-400 hover:text-blue-300">{option.voteTitle}</a>
							{#if option.location.city}
								<span class="text-xs text-gray-400">· {option.location.city}</span>
							{/if}
						</div>
						<TravelChip location={option.location} {originName} onSelect={() => (selectedId = option.optionId)} />
					</li>
				{:else}
					<li class="text-center text-gray-400">No located listings{hideFinished ? ' in open votes' : ''} yet.</li>
				{/each}
			</ul>
		{/if}
	</div>
</div>
