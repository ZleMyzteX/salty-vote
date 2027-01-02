<script lang="ts">
	import type { Snippet } from 'svelte';
	import DatesMismatchChip from '$lib/DatesMismatchChip.svelte';
	import type { StayDates } from '$lib/listingDates';
	import { siteName, siteOf } from '$lib/listingSite';
	import Icon from '$lib/ui/Icon.svelte';
	import type { LightboxPicture } from '$lib/ui/pictureViewer.svelte';
	import type { AirbnbVoteOptionEnrichedDto } from '../../generated/models';
	import ListingFacts from './ListingFacts.svelte';
	import ListingPhoto from './ListingPhoto.svelte';
	import ListingStatus from './ListingStatus.svelte';
	import { listingUrl, ratingText, savedPicture } from './listing';

	/**
	 * The one way an option is shown: picture first, then name, availability, price and journey.
	 * The picture is on top in a narrow card and on the left in a wide one, whatever the window's width.
	 */
	let {
		option,
		gallery = [],
		originName = 'the start',
		vacationDates = null,
		isNew = false,
		selected = false,
		onShowOnMap,
		overlay,
		actions,
		children
	}: {
		option: AirbnbVoteOptionEnrichedDto;
		gallery?: LightboxPicture[];
		originName?: string;
		vacationDates?: StayDates | null;
		/** Added since the user last voted */
		isNew?: boolean;
		/** Highlighted, because it is chosen or shown on the map */
		selected?: boolean;
		onShowOnMap?: () => void;
		/** Top left corner of the picture, e.g. the rank */
		overlay?: Snippet;
		/** Right of the name: edit, delete */
		actions?: Snippet;
		/** Bottom of the card, over its full width: vote controls, scores */
		children?: Snippet;
	} = $props();

	const url = $derived(listingUrl(option));
	const site = $derived(siteOf(url));
	const external = $derived(option.externalData);
	const data = $derived(option.data);
</script>

<article
	class="card @container overflow-hidden transition-colors {selected ? 'border-accent ring-2 ring-accent' : isNew ? 'border-warn/60' : ''}"
>
	<div class="grid @xl:grid-cols-[2fr_3fr]">
		<div class="relative @xl:min-h-64 {savedPicture(option) ? 'aspect-[3/2]' : 'h-24'} @xl:aspect-auto @xl:h-auto">
			<div class="absolute inset-0"><ListingPhoto {option} {gallery} /></div>
			{#if overlay}<div class="absolute top-3 left-3">{@render overlay()}</div>{/if}
		</div>

		<div class="min-w-0 space-y-3 p-4 @xl:p-5">
			<div class="flex items-start justify-between gap-2">
				<div class="min-w-0">
					<h3 class="text-xl leading-tight font-semibold break-words @xl:text-2xl">{option.label}</h3>
					{#if external?.title && external.title !== option.label}
						<p class="mt-1 text-sm break-words text-muted">{external.title}</p>
					{/if}
				</div>
				{#if actions}<div class="-mt-2 -mr-2 flex shrink-0">{@render actions()}</div>{/if}
			</div>

			<div class="flex flex-wrap items-center gap-x-4 gap-y-1.5 text-sm text-muted">
				{#if site}
					<span class="badge">{site.name}</span>
				{:else if url}
					<span class="badge badge-warn">Website not supported</span>
					<span>Details and availability cannot be fetched</span>
				{/if}
				{#if external}
					<span class="inline-flex items-center gap-1.5"><Icon name="star" /> {ratingText(external)}</span>
				{/if}
				{#if option.isMine}
					<span class="badge badge-accent">Your entry</span>
				{:else if option.createdByUsername}
					<span>added by {option.createdByUsername}</span>
				{/if}
				{#if isNew}<span class="badge badge-warn">New since your vote</span>{/if}
			</div>

			<div class="empty:hidden">
				<ListingStatus availability={option.availability} link={data?.airbnbLink} />
			</div>
			<DatesMismatchChip link={data?.airbnbLink} {vacationDates} />

			<ListingFacts {option} {originName} {onShowOnMap} />

			{#if data?.description}<p class="text-sm break-words whitespace-pre-line text-muted">{data.description}</p>{/if}
			{#if data?.benefits || data?.disadvantages}
				<ul class="space-y-1.5 text-sm">
					{#if data.benefits}
						<li class="flex gap-2">
							<span class="mt-0.5 text-good"><Icon name="plus" /></span>
							<span class="min-w-0 break-words"><span class="sr-only">Benefits: </span>{data.benefits}</span>
						</li>
					{/if}
					{#if data.disadvantages}
						<li class="flex gap-2">
							<span class="mt-0.5 text-bad"><Icon name="minus" /></span>
							<span class="min-w-0 break-words"><span class="sr-only">Disadvantages: </span>{data.disadvantages}</span>
						</li>
					{/if}
				</ul>
			{/if}

			{#if url}
				<a href={url} target="_blank" rel="noopener noreferrer" class="link inline-flex min-h-8 items-center gap-1.5 text-sm">
					View on {siteName(url)}
					<Icon name="external" />
				</a>
			{/if}
		</div>
	</div>
	{#if children}<div class="border-t border-line p-3 @xl:px-5">{@render children()}</div>{/if}
</article>
