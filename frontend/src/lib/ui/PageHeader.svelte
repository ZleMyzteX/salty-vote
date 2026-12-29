<script lang="ts">
	import type { Snippet } from 'svelte';
	import Icon from './Icon.svelte';

	/** Top of every page except the homepage: where am I, where do I go back to, what can I do here. */
	let {
		title,
		subtitle = '',
		back,
		meta,
		actions
	}: {
		title: string;
		subtitle?: string;
		back?: { href: string; label: string };
		/** Badges and facts below the title */
		meta?: Snippet;
		actions?: Snippet;
	} = $props();
</script>

<header class="mb-6 sm:mb-8">
	{#if back}
		<a href={back.href} class="mb-2 -ml-1 inline-flex min-h-11 items-center gap-1 text-sm font-medium text-muted hover:text-ink">
			<Icon name="chevron-left" />
			{back.label}
		</a>
	{/if}
	<div class="flex flex-col gap-4 sm:flex-row sm:items-start sm:justify-between">
		<div class="min-w-0">
			<h1 class="text-3xl font-bold tracking-tight break-words sm:text-4xl">{title}</h1>
			{#if subtitle}<p class="mt-2 max-w-prose whitespace-pre-line text-muted">{subtitle}</p>{/if}
			{#if meta}<div class="mt-3 flex flex-wrap items-center gap-2 text-sm text-muted">{@render meta()}</div>{/if}
		</div>
		{#if actions}<div class="flex shrink-0 flex-wrap gap-2">{@render actions()}</div>{/if}
	</div>
</header>
