<script lang="ts">
	import type { AirbnbVoteOptionEnrichedDto, TravelOriginDto } from '../../generated/models';
	import ListingMap from './ListingMap.svelte';
	import MapLegend from './MapLegend.svelte';
	import { optionMarker } from './markers';

	export let options: AirbnbVoteOptionEnrichedDto[];
	export let origin: TravelOriginDto | null;
	export let selectedId: number | null = null;
	export let onSelect: (id: number) => void;
	// Offered for options without location that the user may edit
	export let onSetLocation: ((id: number) => void) | null = null;

	// Collapsed by default so the options come first; bind it to open the map from outside
	export let open = false;
	// Text shown inside an option's dot, by option id
	export let badges: Record<number, string> = {};
	export let height = '50vh';
	export let popups = true;
	export let closeLabel = 'Hide';

	$: originName = origin?.name ?? 'the start';
	$: markers = options
		.filter((o) => o.location)
		.map((o) => ({
			...optionMarker(
				{
					id: o.id,
					label: o.label,
					location: o.location!,
					hasPicture: o.externalData?.hasPictureDownloaded,
					link: o.externalData?.sourceUrl || o.data?.airbnbLink
				},
				originName
			),
			badge: badges[o.id]
		}));
	$: unlocated = options.filter((o) => !o.location);
</script>

<div id="vote-map" class="scroll-mt-4 rounded-2xl border-2 border-gray-700 bg-gradient-to-br from-gray-800/80 to-gray-900/80 p-4 shadow-2xl backdrop-blur-sm sm:p-6">
	<button
		type="button"
		on:click={() => (open = !open)}
		aria-expanded={open}
		class="flex w-full items-center justify-between text-left"
	>
		<h2 class="text-lg font-bold text-white sm:text-xl">🗺️ Map</h2>
		<span class="text-sm text-gray-400">
			{markers.length}/{options.length} located · {open ? closeLabel : 'Show'}
		</span>
	</button>

	{#if open}
		<div class="mt-4">
			{#key popups}
				<ListingMap
					{markers}
					{origin}
					{selectedId}
					{height}
					{popups}
					{onSelect}
					ariaLabel="Map of this vote's listings and the distance from {originName}"
				/>
			{/key}
			<slot name="selected" />
			<MapLegend {originName} />

			{#if unlocated.length > 0}
				<div class="mt-4">
					<h3 class="mb-2 text-sm font-semibold text-gray-300">No location yet</h3>
					<ul class="space-y-1">
						{#each unlocated as option (option.id)}
							<li class="flex items-center justify-between gap-2 rounded-lg bg-gray-700/40 px-3 py-2 text-sm text-gray-200">
								<span class="min-w-0 truncate">{option.label}</span>
								{#if option.canEdit && onSetLocation}
									<button
										type="button"
										on:click={() => onSetLocation?.(option.id)}
										class="flex-shrink-0 rounded-lg bg-blue-600 px-2 py-1 text-xs font-semibold text-white hover:bg-blue-700"
									>
										Set location
									</button>
								{/if}
							</li>
						{/each}
					</ul>
				</div>
			{/if}
		</div>
	{/if}
</div>
