<script lang="ts">
	import { getLocationApi, handleApiError } from '$lib/apiHelpers';
	import { ResponseError } from '../../generated/runtime';
	import type { GeocodeResultDto } from '../../generated/models';
	import ListingMap from './ListingMap.svelte';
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
					colour: '#60a5fa',
					popup: { title: location.displayName || 'Chosen location', lines: [] }
				} satisfies MapMarker
			]
		: [];

	const inputClass =
		'w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50';
</script>

<div class="space-y-3">
	<p class="text-sm text-gray-300">
		{#if location}
			📍 {location.displayName || [location.city, location.countryCode].filter(Boolean).join(', ') || `${location.latitude.toFixed(4)}, ${location.longitude.toFixed(4)}`}
			<span class="text-xs text-gray-400">({sourceLabel(location.source)})</span>
		{:else}
			<span class="text-gray-400">No location yet – search a place or pick it on the map.</span>
		{/if}
	</p>

	<div class="flex gap-2">
		<input
			type="search"
			bind:value={query}
			on:keydown={handleKeydown}
			placeholder="City or address, e.g. Medveja"
			aria-label="Search a place"
			class={inputClass}
		/>
		<button
			type="button"
			on:click={search}
			disabled={searching || query.trim().length < 2}
			class="rounded-xl bg-gray-600 px-4 py-2 text-sm font-semibold text-white transition-all hover:bg-gray-500 disabled:opacity-50"
		>
			{searching ? 'Searching…' : 'Search'}
		</button>
	</div>

	{#if searchError}
		<p class="text-sm text-red-400">{searchError}</p>
	{:else if results && results.length === 0}
		<p class="text-sm text-gray-400">No results for “{lastQuery}”.</p>
	{:else if results}
		<ul class="divide-y divide-gray-700 overflow-hidden rounded-xl border border-gray-600">
			{#each results as result}
				<li>
					<button
						type="button"
						on:click={() => choose(result)}
						class="w-full bg-gray-800/60 px-3 py-2 text-left text-sm text-gray-200 hover:bg-gray-700"
					>
						{result.displayName}
					</button>
				</li>
			{/each}
		</ul>
	{/if}

	<div class="flex flex-wrap gap-2">
		<button
			type="button"
			on:click={() => (picking = !picking)}
			class="rounded-lg border border-gray-600 bg-gray-700/50 px-3 py-1.5 text-sm font-semibold text-white hover:bg-gray-600/50"
		>
			{picking ? 'Hide map' : '🗺️ Pick on map'}
		</button>
		{#if location}
			<button
				type="button"
				on:click={() => onChange(null)}
				class="rounded-lg border border-red-800 bg-red-900/20 px-3 py-1.5 text-sm font-semibold text-red-300 hover:bg-red-900/40"
			>
				Clear location
			</button>
		{/if}
	</div>

	{#if picking}
		<p class="text-xs text-gray-400">Click the map to place the pin.</p>
		<ListingMap
			markers={pinMarkers}
			editable
			refit={false}
			onPick={pick}
			height="18rem"
			ariaLabel="Map to pick the listing's location"
		/>
	{/if}
</div>
