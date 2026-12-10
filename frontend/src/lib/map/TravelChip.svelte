<script lang="ts">
	import type { OptionLocationDto } from '../../generated/models';
	import { noRouteReason, routeText, straightLineText } from './travel';

	export let location: OptionLocationDto | undefined;
	export let originName: string;
	// With a flight, the road route is secondary: the straight line comes first
	export let flightNeeded = false;
	// Shows the option on the map
	export let onSelect: (() => void) | null = null;

	$: route = location ? routeText(location) : null;
	$: text = location
		? route
			? flightNeeded
				? `${straightLineText(location)} · ${route} by road`
				: `${route} from ${originName}`
			: straightLineText(location)
		: null;
	$: tooltip = location
		? [route ? null : noRouteReason(location), location.approximate ? 'Approximate location' : null]
				.filter(Boolean)
				.join(' · ')
		: '';
</script>

{#if text}
	{#if onSelect}
		<button
			type="button"
			on:click|stopPropagation={onSelect}
			title={tooltip ? `${tooltip} – show on map` : 'Show on map'}
			class="rounded-md sm:whitespace-nowrap text-left text-blue-300 underline decoration-dotted underline-offset-2 hover:text-blue-200"
		>
			{text}
		</button>
	{:else}
		<span class="sm:whitespace-nowrap" title={tooltip}>{text}</span>
	{/if}
{/if}
