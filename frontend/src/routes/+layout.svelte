<script lang="ts">
	// Not in app.css: Tailwind would inline it with paths to font files that the build does not contain
	import '@fontsource-variable/bricolage-grotesque/wght.css';
	import '../app.css';
	import { page } from '$app/state';
	import favicon from '$lib/assets/favicon.svg';
	import Icon from '$lib/ui/Icon.svelte';
	import Lightbox from '$lib/ui/Lightbox.svelte';

	let { children } = $props();

	const onMap = $derived(page.url.pathname === '/map');
	const navClass = 'btn btn-quiet aria-[current]:bg-raised aria-[current]:text-ink';
</script>

<svelte:head>
	<title>SaltyVote</title>
	<link rel="icon" href={favicon} />
</svelte:head>

<div class="border-b border-line">
	<div class="mx-auto flex max-w-6xl items-center justify-between gap-4 px-4 py-2 sm:px-6">
		<a href="/" class="inline-flex min-h-11 items-center gap-2 font-display text-lg font-bold tracking-tight">
			<img src={favicon} alt="" class="size-6" />
			SaltyVote
		</a>
		<nav aria-label="Main" class="flex gap-1">
			<a href="/" class={navClass} aria-current={onMap ? undefined : 'page'}>Votes</a>
			<a href="/map" class={navClass} aria-current={onMap ? 'page' : undefined}><Icon name="map" /> Map</a>
		</nav>
	</div>
</div>

<main>{@render children?.()}</main>

<Lightbox />
