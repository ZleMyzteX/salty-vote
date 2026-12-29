<script lang="ts">
	import { getLocationApi, handleApiError } from '$lib/apiHelpers';
	import { ResponseError } from '../../generated/runtime';
	import type { GeocodeResultDto } from '../../generated/models';
	import ListingMap from './ListingMap.svelte';
	import Icon from '$lib/ui/Icon.svelte';
	import type { LocationDraft } from './location';
	import type { MapMarker } from './markers';
	import { sourceLabel } from './travel';

	export let location: LocationDraft | null;
	export let onChange: (location: LocationDraft | null) => void;

	let query = '';
	let lastQuery = '';
	let searching = false;
	let searchError = '';
	let results: GeocodeResultDto[] | null = null;
	let picking = false;

	async function search() {
		const q = query.trim();
		// The server caches results, so searching the same text again costs no extra geocoder request
		if (q.length < 2 || searching) return;
		searching = true;
		searchError = '';
		results = null;
		try {
			results = await getLocationApi().geocode({ q });
			lastQuery = q;
		} catch (err) {
			searchError =
				err instanceof ResponseError && err.response.status === 503
					? 'Search temporarily unavailable, try again in a moment or pick on the map'
					: await handleApiError(err);
		} finally {
			searching = false;
		}
	}

	function choose(result: GeocodeResultDto) {
		onChange({
			latitude: result.latitude,
			longitude: result.longitude,
			city: result.city,
			countryCode: result.countryCode,
			displayName: result.displayName,
			source: 'GEOCODED'
		});
		results = null;
	}

	function pick(latitude: number, longitude: number) {
		onChange({
			latitude,
			longitude,
			// The pin carries no place name; keep the one searched before, if any
			city: location?.city,
			countryCode: location?.countryCode,
			displayName: `Pinned at ${latitude.toFixed(4)}, ${longitude.toFixed(4)}`,
			source: 'MANUAL_PIN'
		});
	}

	function handleKeydown(event: KeyboardEvent) {
		if (event.key === 'Enter') {
			// The surrounding form must not submit
			event.preventDefault();
			search();
		}
	}

	$: pinMarkers = location
		? [
				{
					id: -1,
					latitude: location.latitude,
					longitude: location.longitude,
					label: location.displayName || 'Chosen location',
					colour: 'var(--color-accent)',
					popup: { lines: [] }
				} satisfies MapMarker
			]
		: [];
</script>

<div class="space-y-3">
	<p class="flex gap-2 text-sm">
		<Icon name="pin" class="mt-0.5 size-4 text-muted" />
		{#if location}
			<span class="min-w-0 break-words">
				{location.displayName || [location.city, location.countryCode].filter(Boolean).join(', ') || `${location.latitude.toFixed(4)}, ${location.longitude.toFixed(4)}`}
				<span class="text-muted">({sourceLabel(location.source)})</span>
			</span>
		{:else}
			<span class="text-muted">No location yet. Search a place or pick it on the map.</span>
		{/if}
	</p>

	<div class="flex gap-2">
		<input
			type="search"
			bind:value={query}
			on:keydown={handleKeydown}
			placeholder="City or address, e.g. Medveja"
			aria-label="Search a place"
			class="field"
		/>
		<button type="button" on:click={search} disabled={searching || query.trim().length < 2} class="btn btn-secondary">
			{searching ? 'Searching…' : 'Search'}
		</button>
	</div>

	{#if searchError}
		<p role="alert" class="text-sm text-bad">{searchError}</p>
	{:else if results && results.length === 0}
		<p role="status" class="text-sm text-muted">No results for “{lastQuery}”.</p>
	{:else if results}
		<ul aria-label="Search results" class="divide-y divide-line overflow-hidden rounded-xl bg-raised">
			{#each results as result}
				<li>
					<button
						type="button"
						on:click={() => choose(result)}
						class="min-h-11 w-full px-3.5 py-2 text-left text-sm hover:text-accent focus-visible:-outline-offset-2"
					>
						{result.displayName}
					</button>
				</li>
			{/each}
		</ul>
	{/if}

	<div class="flex flex-wrap gap-2">
		<button type="button" on:click={() => (picking = !picking)} aria-expanded={picking} class="btn btn-secondary">
			<Icon name="map" />
			{picking ? 'Hide map' : 'Pick on map'}
		</button>
		{#if location}
			<button type="button" on:click={() => onChange(null)} class="btn btn-danger">Clear location</button>
		{/if}
	</div>

	{#if picking}
		<p class="text-sm text-muted">Click the map to place the pin.</p>
		<ListingMap
			markers={pinMarkers}
			refit={false}
			onPick={pick}
			height="18rem"
			ariaLabel="Map to pick the listing's location"
		/>
	{/if}
</div>
