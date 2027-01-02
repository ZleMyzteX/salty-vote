<script lang="ts">
	import type { AirbnbVoteOptionEnrichedDto, TravelOriginDto } from '../../generated/models';
	import { savedPicture } from '$lib/listing/listing';
	import Icon from '$lib/ui/Icon.svelte';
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
					pictureUrl: savedPicture(o)?.url,
					link: o.externalData?.sourceUrl || o.data?.airbnbLink
				},
				originName
			),
			badge: badges[o.id]
		}));
	$: unlocated = options.filter((o) => !o.location);
</script>

<div id="vote-map" class="card scroll-mt-4 px-4 py-2 sm:px-5">
	<button
		type="button"
		on:click={() => (open = !open)}
		aria-expanded={open}
		class="flex min-h-11 w-full items-center justify-between gap-3 rounded-lg text-left"
	>
		<h2 class="section-title">Map</h2>
		<span class="flex items-center gap-3 text-sm text-muted">
			<span class="tabular-nums">{markers.length} of {options.length} located</span>
			<span class="inline-flex items-center gap-1 font-medium text-accent">
				{open ? closeLabel : 'Show'}
				<Icon name={open ? 'chevron-up' : 'chevron-down'} />
			</span>
		</span>
	</button>

	{#if open}
		<div class="pt-2 pb-2">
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
				<div class="mt-4 border-t border-line pt-3">
					<h3 class="text-sm font-semibold">No location yet</h3>
					<ul class="divide-y divide-line">
						{#each unlocated as option (option.id)}
							<li class="flex min-h-11 items-center justify-between gap-3 text-sm text-muted">
								<span class="min-w-0 truncate">{option.label}</span>
								{#if option.canEdit && onSetLocation}
									<button
										type="button"
										on:click={() => onSetLocation?.(option.id)}
										class="link inline-flex min-h-11 shrink-0 items-center gap-1.5"
									>
										<Icon name="pin" />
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
