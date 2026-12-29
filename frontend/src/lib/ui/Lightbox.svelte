<script lang="ts">
	import Icon from './Icon.svelte';
	import { closeLightbox, lightbox } from './pictureViewer.svelte';

	let dialog: HTMLDialogElement;
	let touchStartX: number | null = null;
	let failedSrc = $state('');

	const picture = $derived(lightbox.pictures[lightbox.index]);
	const count = $derived(lightbox.pictures.length);

	$effect(() => {
		// The browser's own modal: above everything, focus stays inside and returns to the thumbnail
		if (picture && !dialog.open) dialog.showModal();
		if (!picture && dialog.open) dialog.close();
	});

	function step(by: number) {
		if (count > 1) lightbox.index = (lightbox.index + by + count) % count;
	}

	function onkeydown(event: KeyboardEvent) {
		if (event.key === 'ArrowLeft') step(-1);
		if (event.key === 'ArrowRight') step(1);
	}

	function ontouchend(event: TouchEvent) {
		if (touchStartX === null) return;
		const moved = event.changedTouches[0].clientX - touchStartX;
		touchStartX = null;
		if (Math.abs(moved) > 50) step(moved > 0 ? -1 : 1);
	}

	// Everything around the picture and its controls closes the viewer
	function onclick(event: MouseEvent) {
		if (!(event.target as Element).closest('img, button, figcaption')) closeLightbox();
	}

	const controlClass = 'btn btn-icon absolute z-10 rounded-full bg-canvas/80 text-ink hover:bg-raised';
</script>

<!-- svelte-ignore a11y_click_events_have_key_events, a11y_no_noninteractive_element_interactions -->
<dialog
	bind:this={dialog}
	aria-label={picture ? `Picture of ${picture.title}` : 'Picture'}
	class="m-0 h-dvh max-h-none w-screen max-w-none bg-transparent p-0 text-ink backdrop:bg-black/95"
	onclose={closeLightbox}
	{onclick}
	{onkeydown}
	ontouchstart={(e) => (touchStartX = e.touches.length === 1 ? e.touches[0].clientX : null)}
	{ontouchend}
>
	{#if picture}
		<figure class="flex h-full flex-col items-center justify-center gap-4 p-4 sm:px-20">
			{#if failedSrc === picture.src}
				<p class="text-muted">This picture could not be loaded.</p>
			{:else}
				{#key picture.src}
					<img
						src={picture.src}
						alt={picture.title}
						onerror={() => (failedSrc = picture.src)}
						class="min-h-0 max-w-full rounded-lg object-contain"
					/>
				{/key}
			{/if}
			<figcaption class="max-w-prose shrink-0 text-center">
				<p class="font-display text-lg font-semibold">{picture.title}</p>
				<p class="text-sm text-muted">
					{picture.detail ?? ''}{picture.detail && count > 1 ? ' · ' : ''}{count > 1 ? `${lightbox.index + 1} of ${count}` : ''}
				</p>
			</figcaption>
		</figure>
		<button type="button" onclick={closeLightbox} aria-label="Close picture" class="{controlClass} top-4 right-4">
			<Icon name="x" class="size-5" />
		</button>
		{#if count > 1}
			<button type="button" onclick={() => step(-1)} aria-label="Previous picture" class="{controlClass} top-1/2 left-4 -translate-y-1/2">
				<Icon name="chevron-left" class="size-5" />
			</button>
			<button type="button" onclick={() => step(1)} aria-label="Next picture" class="{controlClass} top-1/2 right-4 -translate-y-1/2">
				<Icon name="chevron-right" class="size-5" />
			</button>
		{/if}
	{/if}
</dialog>
