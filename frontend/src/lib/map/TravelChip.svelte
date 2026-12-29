<script lang="ts">
	import type { OptionLocationDto } from '../../generated/models';
	import Icon from '$lib/ui/Icon.svelte';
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
			class="link inline-flex items-center gap-1.5 text-left"
		>
			<Icon name="map" />
			{text}
		</button>
	{:else}
		<span class="inline-flex items-center gap-1.5" title={tooltip}><Icon name="map" /> {text}</span>
	{/if}
{/if}
