<script lang="ts">
	import { listingPictures, savedPicture, type Listing } from '$lib/listing/listing';
	import ListingPhoto from '$lib/listing/ListingPhoto.svelte';
	import { openLightbox, type LightboxPicture } from '$lib/ui/pictureViewer.svelte';

	/** Small picture that opens full size. The class sets its size. */
	let {
		option,
		gallery = [],
		class: className = 'h-12 w-16'
	}: { option: Listing | undefined; gallery?: LightboxPicture[]; class?: string } = $props();
</script>

{#if option && savedPicture(option)}
	<button
		type="button"
		aria-label="View picture of {option.label} full size"
		class="block shrink-0 overflow-hidden rounded-lg {className}"
		onclick={() => openLightbox(gallery.length ? gallery : listingPictures([option]), option.id)}
	>
		<ListingPhoto {option} zoom={false} />
	</button>
{:else if option}
	<span class="block shrink-0 overflow-hidden rounded-lg {className}"><ListingPhoto {option} zoom={false} /></span>
{/if}
