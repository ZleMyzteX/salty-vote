<script lang="ts">
	import type { OptionLocationDto } from '../../generated/models';
	import { formatDistance, formatDuration, hasRoute, noRouteReason } from './travel';

	export let location: OptionLocationDto | undefined;
	export let originName = 'Vienna';
	// With a flight, the road route is secondary: the straight line comes first
	export let flightNeeded = false;
	// Shows the option on the map
	export let onSelect: (() => void) | null = null;

	$: route = location && hasRoute(location)
		? `🚗 ${formatDistance(location.routeDistanceKm!)} · ${formatDuration(location.routeDurationMinutes!)}`
		: null;
	$: straight = location ? `📏 ${formatDistance(location.straightLineKm)} straight line` : null;
	$: text = route
		? flightNeeded
			? `${straight} · ${route} by road`
			: `${route} from ${originName}`
		: straight;
	$: tooltip = location
		? [route ? null : noRouteReason(location), location.approximate ? 'Approximate location' : null]
				.filter(Boolean)
				.join(' · ')
		: '';
</script>

{#if location && text}
	{#if onSelect}
		<button
			type="button"
			on:click|stopPropagation={onSelect}
			title={tooltip ? `${tooltip} – show on map` : 'Show on map'}
			class="whitespace-nowrap rounded-md text-left text-blue-300 underline decoration-dotted underline-offset-2 hover:text-blue-200"
		>
			{text}
		</button>
	{:else}
		<span class="whitespace-nowrap" title={tooltip}>{text}</span>
	{/if}
{/if}
