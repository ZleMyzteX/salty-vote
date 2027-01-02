<script lang="ts">
	import { siteName } from '$lib/listingSite';
	import { formatEuro, isEntered } from '$lib/priceCheck';
	import type { AirbnbVoteOptionEnrichedDto } from '../../generated/models';
	import PriceCheckChip from './PriceCheckChip.svelte';

	/** The entered listing price and how it compares with the website's. Nothing when neither is known. */
	let { option }: { option: Pick<AirbnbVoteOptionEnrichedDto, 'data' | 'availability'> } = $props();

	const entered = $derived(option.data?.airbnbPrice);
	const price = $derived(option.availability?.price);
	const link = $derived(option.data?.airbnbLink);
</script>

{#if isEntered(entered) || price}
	<span class="inline-flex flex-wrap items-center gap-x-2">
		{#if entered && isEntered(entered)}<span>{formatEuro(entered)} on {siteName(link)}</span>{/if}
		{#if price && option.availability}
			<PriceCheckChip {link} {entered} {price} checkedAt={option.availability.checkedAt} />
		{/if}
	</span>
{/if}
