<script lang="ts">
	import { siteName } from '$lib/listingSite';
	import { checkPrice, verdictTexts, type StayPrice } from '$lib/priceCheck';
	import { formatMoment, timeAgo } from '$lib/time';
	import Icon from '$lib/ui/Icon.svelte';
	import Tooltip from '$lib/ui/Tooltip.svelte';

	/** Whether the entered price is what the website charges, explained on hover, focus and tap. */
	let {
		link,
		entered,
		price,
		checkedAt
	}: { link: string | undefined; entered: number | undefined; price: StayPrice; checkedAt: Date } = $props();

	const verdict = $derived(checkPrice(entered, price));
	const texts = $derived(verdictTexts(siteName(link), verdict, price));
</script>

{#if verdict.kind !== 'noPrice'}
	<Tooltip class="inline-flex min-h-6 items-center gap-1.5 text-sm {verdict.kind === 'differs' ? 'text-warn' : 'text-muted'}">
		{#if verdict.kind === 'matches'}
			<span class="text-good"><Icon name="check" /></span>
			<span class="sr-only">{texts.text}</span>
		{:else}
			{#if verdict.kind === 'differs'}<Icon name="alert" />{/if}
			<span>{texts.text}</span>
		{/if}
		{#snippet content()}
			{texts.explanation}
			<span class="block text-muted">Last check: {formatMoment(checkedAt)} ({timeAgo(checkedAt)})</span>
		{/snippet}
	</Tooltip>
{/if}
