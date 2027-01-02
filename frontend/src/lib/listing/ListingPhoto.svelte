<script lang="ts">
	import { optionPictureUrl } from '$lib/apiHelpers';
	import { siteOf } from '$lib/listingSite';
	import Icon from '$lib/ui/Icon.svelte';
	import { openLightbox, type LightboxPicture } from '$lib/ui/pictureViewer.svelte';
	import { listingPictures, type Listing } from './listing';

	/** The listing's picture; fills its container, which sets the size. Opens full size when clicked. */
	let {
		option,
		gallery = [],
		zoom = true
	}: {
		option: Listing;
		/** Pictures to browse in the viewer; without it, only this one */
		gallery?: LightboxPicture[];
		/** false for thumbnails inside another link or button */
		zoom?: boolean;
	} = $props();

	// From other websites, nothing will ever arrive
	const fetching = $derived(!option.externalData && siteOf(option.data?.airbnbLink)?.scraped === true);
	const src = $derived(option.externalData?.hasPictureDownloaded ? optionPictureUrl(option.id) : null);
	// Kept per address, so another picture in the same place starts fresh
	let loadedSrc = $state<string | null>(null);
	let failedSrc = $state<string | null>(null);
	const usable = $derived(src !== null && failedSrc !== src);

	function open(event: MouseEvent) {
		event.stopPropagation();
		openLightbox(gallery.some((p) => p.id === option.id) ? gallery : listingPictures([option]), option.id);
	}
</script>

{#snippet picture()}
	<!-- Not draggable: dragging on it must move the card, not the picture -->
	<img
		{src}
		alt={zoom ? '' : option.label}
		loading="lazy"
		draggable="false"
		onload={() => (loadedSrc = src)}
		onerror={() => (failedSrc = src)}
		class="size-full object-cover transition-opacity duration-300 {loadedSrc === src ? 'opacity-100' : 'opacity-0'}"
	/>
{/snippet}

{#if usable}
	{#if zoom}
		<button
			type="button"
			onclick={open}
			aria-label="View picture of {option.label} full size"
			class="group/photo relative block size-full overflow-hidden bg-raised focus-visible:-outline-offset-2 {loadedSrc === src ? '' : 'animate-pulse'}"
		>
			{@render picture()}
			<span class="absolute right-3 bottom-3 flex size-9 items-center justify-center rounded-full bg-canvas/80 text-ink opacity-80 transition-opacity group-hover/photo:opacity-100">
				<Icon name="expand" />
			</span>
		</button>
	{:else}
		<span class="block size-full overflow-hidden bg-raised">{@render picture()}</span>
	{/if}
{:else}
	<span class="flex size-full flex-col items-center justify-center gap-1 bg-raised p-2 text-center text-xs text-faint">
		<Icon name="image" class="size-6" />
		{#if zoom}{fetching ? 'Fetching listing details…' : 'No picture available'}{/if}
	</span>
{/if}
