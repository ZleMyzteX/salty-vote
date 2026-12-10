<script lang="ts">
	import { onMount } from 'svelte';
	import type { AirbnbVoteOptionEnrichedDto, TravelOriginDto } from '../../generated/models';
	import ListingMap from './ListingMap.svelte';
	import { travelOrigin } from './location';
	import { optionMarker } from './markers';
	import { DRIVE_BAND_COLOURS, DRIVE_BAND_LABELS, type DriveBand } from './travel';

	export let options: AirbnbVoteOptionEnrichedDto[];
	export let selectedId: number | null = null;
	export let onSelect: (id: number) => void;
	// Offered for options without location that the user may edit
	export let onSetLocation: ((id: number) => void) | null = null;

	let open = true;
	let origin: TravelOriginDto | null = null;

	onMount(async () => {
		origin = await travelOrigin().catch(() => null);
	});

	$: originName = origin?.name ?? 'the start';
	$: markers = options
		.filter((o) => o.location)
		.map((o) =>
			optionMarker(
				{
					id: o.id,
					label: o.label,
					location: o.location!,
					hasPicture: o.externalData?.hasPictureDownloaded,
					link: o.externalData?.sourceUrl || o.data?.airbnbLink
				},
				originName
			)
		);
	$: unlocated = options.filter((o) => !o.location);
	const bands = Object.keys(DRIVE_BAND_COLOURS) as DriveBand[];
</script>

<div class="rounded-2xl border-2 border-gray-700 bg-gradient-to-br from-gray-800/80 to-gray-900/80 p-4 shadow-2xl backdrop-blur-sm sm:p-6">
	<button
		type="button"
		on:click={() => (open = !open)}
		aria-expanded={open}
		class="flex w-full items-center justify-between text-left"
	>
		<h2 class="text-lg font-bold text-white sm:text-xl">🗺️ Map</h2>
		<span class="text-sm text-gray-400">
			{markers.length}/{options.length} located · {open ? 'Hide' : 'Show'}
		</span>
	</button>

	{#if open}
		<div class="mt-4">
			<ListingMap
				{markers}
				{origin}
				{selectedId}
				{onSelect}
				ariaLabel="Map of this vote's listings and the distance from {originName}"
			/>
			<div class="mt-2 flex flex-wrap gap-3 text-xs text-gray-400">
				<span>🏠 {originName}</span>
				{#each bands as band}
					<span class="flex items-center gap-1">
						<span class="inline-block h-3 w-3 rounded-full" style="background: {DRIVE_BAND_COLOURS[band]}"></span>
						{DRIVE_BAND_LABELS[band]}
					</span>
				{/each}
			</div>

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
