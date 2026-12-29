<script lang="ts">
	import { formatEuro, isEntered } from '$lib/priceCheck';
	import type { AirbnbVoteOptionEnrichedDto } from '../../generated/models';
	import PriceCheckChip from './PriceCheckChip.svelte';

	/** The entered Airbnb price and how it compares with Airbnb. Nothing when neither is known. */
	let { option }: { option: Pick<AirbnbVoteOptionEnrichedDto, 'data' | 'availability'> } = $props();

	const entered = $derived(option.data?.airbnbPrice);
	const price = $derived(option.availability?.price);
</script>

{#if isEntered(entered) || price}
	<span class="inline-flex flex-wrap items-center gap-x-2">
		{#if entered && isEntered(entered)}<span>{formatEuro(entered)} on Airbnb</span>{/if}
		{#if price && option.availability}
			<PriceCheckChip {entered} {price} checkedAt={option.availability.checkedAt} />
		{/if}
	</span>
{/if}
