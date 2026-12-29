<script lang="ts">
	import { onMount } from 'svelte';
	import { getLocationApi, handleApiError } from '$lib/apiHelpers';
	import ListingMap from '$lib/map/ListingMap.svelte';
	import { travelOrigin } from '$lib/map/location';
	import { optionMarker } from '$lib/map/markers';
	import TravelChip from '$lib/map/TravelChip.svelte';
	import MapLegend from '$lib/map/MapLegend.svelte';
	import { compareByDistance } from '$lib/map/travel';
	import PageHeader from '$lib/ui/PageHeader.svelte';
	import StateMessage from '$lib/ui/StateMessage.svelte';
	import type { MapOptionDto, TravelOriginDto } from '../../generated/models';

	let options: MapOptionDto[] = [];
	let origin: TravelOriginDto | null = null;
	let loading = true;
	let error = '';

	let voteFilter: number | 'all' = 'all';
	let hideFinished = true;
	let selectedId: number | null = null;
	let mapElement: HTMLElement;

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

	function select(id: number) {
		selectedId = id;
		document.getElementById(`map-option-${id}`)?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
	}

	// On a phone the map is above the list, usually out of view
	function showOnMap(id: number) {
		selectedId = id;
		mapElement.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
	}
</script>

<div class="page">
	<PageHeader title="All listings on the map" />

	{#if loading}
		<StateMessage kind="loading" title="Loading map" />
	{:else if error}
		<StateMessage kind="error" title="The map could not be loaded" text={error} />
	{:else}
		<div class="mb-4 flex flex-wrap items-center gap-x-6 gap-y-2">
			<label class="flex min-w-0 items-center gap-3 text-sm text-muted max-sm:w-full">
				Vote
				<select bind:value={voteFilter} class="field sm:w-64">
					<option value="all">All votes</option>
					{#each votes.filter((v) => !hideFinished || !v.done) as vote (vote.id)}
						<option value={vote.id}>{vote.title}</option>
					{/each}
				</select>
			</label>
			<label class="flex min-h-11 items-center gap-2.5 text-sm text-muted">
				<input type="checkbox" bind:checked={hideFinished} class="checkbox" />
				Hide finished votes
			</label>
		</div>

		<div class="grid items-start gap-6 lg:grid-cols-[3fr_2fr] lg:gap-8">
			<div
				bind:this={mapElement}
				class="min-w-0 scroll-mt-4 [--map-height:45vh] lg:sticky lg:top-4 lg:[--map-height:calc(100vh-18rem)]"
			>
				<ListingMap
					{markers}
					{origin}
					{selectedId}
					height="var(--map-height)"
					onSelect={select}
					ariaLabel="Map of all listings of all votes"
				/>
				<MapLegend {originName} />
			</div>

			<ul class="min-w-0 divide-y divide-line border-y border-line">
				{#each shown as option (option.optionId)}
					<li
						id="map-option-{option.optionId}"
						class="scroll-my-4 px-3 py-3 text-sm transition-colors {selectedId === option.optionId ? 'bg-raised' : ''}"
					>
						<p class="font-display text-base font-semibold break-words">{option.label}</p>
						<p class="break-words text-muted">
							<a href="/votes/{option.voteId}" class="link inline-flex min-h-11 items-center lg:min-h-8">{option.voteTitle}</a>
							{#if option.location.city}
								<span>· {option.location.city}</span>
							{/if}
						</p>
						<div class="flex min-h-11 lg:min-h-8">
							<TravelChip location={option.location} {originName} onSelect={() => showOnMap(option.optionId)} />
						</div>
					</li>
				{:else}
					<li class="px-3 py-10 text-center text-sm text-muted">
						No located listings{hideFinished ? ' in open votes' : ''} yet.
					</li>
				{/each}
			</ul>
		</div>
	{/if}
</div>
