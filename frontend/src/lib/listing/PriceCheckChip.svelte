<script lang="ts">
	import { checkPrice, verdictTexts, type StayPrice } from '$lib/priceCheck';
	import { formatMoment, timeAgo } from '$lib/time';
	import Icon from '$lib/ui/Icon.svelte';
	import Tooltip from '$lib/ui/Tooltip.svelte';

	/** Whether the entered price is what Airbnb charges, explained on hover, focus and tap. */
	let { entered, price, checkedAt }: { entered: number | undefined; price: StayPrice; checkedAt: Date } = $props();

	const verdict = $derived(checkPrice(entered, price));
	const texts = $derived(verdictTexts(verdict, price));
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
