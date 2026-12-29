<script lang="ts">
	import type { Snippet } from 'svelte';
	import Icon, { type IconName } from './Icon.svelte';

	/** A whole page or section that has nothing to show yet: loading, failed or empty. */
	let {
		kind,
		title,
		text = '',
		icon,
		children
	}: { kind: 'loading' | 'error' | 'empty'; title: string; text?: string; icon?: IconName; children?: Snippet } = $props();
</script>

<div class="flex flex-col items-center px-4 py-16 text-center" role={kind === 'error' ? 'alert' : 'status'}>
	{#if kind === 'loading'}
		<span class="size-8 animate-spin rounded-full border-2 border-line-strong border-t-accent"></span>
	{:else}
		<span class="flex size-12 items-center justify-center rounded-full bg-raised {kind === 'error' ? 'text-bad' : 'text-muted'}">
			<Icon name={icon ?? (kind === 'error' ? 'alert' : 'info')} class="size-6" />
		</span>
	{/if}
	<p class="mt-4 font-display text-lg font-semibold">{title}</p>
	{#if text}<p class="mt-1 max-w-prose text-sm text-muted">{text}</p>{/if}
	{#if children}<div class="mt-5 flex flex-wrap justify-center gap-2">{@render children()}</div>{/if}
</div>
