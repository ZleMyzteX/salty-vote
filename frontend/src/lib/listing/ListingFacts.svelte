<script lang="ts">
	import TravelChip from '$lib/map/TravelChip.svelte';
	import Icon from '$lib/ui/Icon.svelte';
	import type { AirbnbVoteOptionEnrichedDto } from '../../generated/models';

	/** Prices, place and journey of an option, always in the same order. */
	let {
		option,
		originName = 'the start',
		onShowOnMap
	}: {
		option: Pick<AirbnbVoteOptionEnrichedDto, 'data' | 'location'>;
		originName?: string;
		onShowOnMap?: () => void;
	} = $props();

	const data = $derived(option.data);
	const euro = (amount: number) =>
		new Intl.NumberFormat('en', { style: 'currency', currency: 'EUR', trailingZeroDisplay: 'stripIfInteger' } as Intl.NumberFormatOptions).format(amount);
	const itemClass = 'flex items-center gap-1.5';
</script>

{#if data}
	<div class="space-y-2 text-sm text-muted">
		{#if data.totalPrice > 0 || data.airbnbPrice > 0}
			<p class="flex flex-wrap items-baseline gap-x-3">
				{#if data.totalPrice > 0}
					<span><strong class="text-lg font-semibold text-ink">{euro(data.totalPrice)}</strong> total per person</span>
				{/if}
				{#if data.airbnbPrice > 0}<span>{euro(data.airbnbPrice)} on Airbnb</span>{/if}
			</p>
		{/if}
		<ul class="flex flex-wrap gap-x-4 gap-y-1.5">
			{#if data.country}<li class={itemClass}><Icon name="pin" /> {data.country}</li>{/if}
			<li class={itemClass}>
				<Icon name={data.flightNeeded ? 'plane' : 'car'} />
				{data.flightNeeded ? 'Flight' : 'Car'}{data.travelTime > 0 ? `, ${data.travelTime} h` : ''}
			</li>
			{#if option.location}
				<li class="flex">
					<TravelChip location={option.location} {originName} flightNeeded={data.flightNeeded} onSelect={onShowOnMap ?? null} />
				</li>
			{/if}
		</ul>
	</div>
{/if}
