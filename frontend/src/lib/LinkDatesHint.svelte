<script lang="ts">
	import Icon from '$lib/ui/Icon.svelte';
	import { compareLinkDates, formatDateRange, withDates, type StayDates } from '$lib/listingDates';
	import { siteName, siteOf } from '$lib/listingSite';

	export let link: string;
	export let vacationDates: StayDates | null = null;
	export let disabled = false;
	export let onLinkChange: (link: string) => void;
	// Only where the vacation dates can be edited; without it, no hint is shown for this case
	export let onUseAsVacationDates: ((dates: StayDates) => void) | null = null;

	const buttonClass = 'link flex min-h-11 items-center text-left disabled:opacity-50';

	$: comparison = compareLinkDates(link, vacationDates);
	$: site = siteOf(link);
	// Without a check, hints about what gets checked would be wrong
	$: unchecked = site !== null && !site.checked;
</script>

<!-- Always present, so screen readers announce a hint that appears later -->
<div aria-live="polite" class="text-sm">
	{#if unchecked}
		<p class="mt-2 text-muted">{siteName(link)} cannot be checked automatically. Please enter the price yourself.</p>
	{/if}
	{#if comparison.kind === 'same'}
		<p class="mt-2 flex items-center gap-2 text-muted"><Icon name="check" /> Dates match</p>
	{:else if comparison.kind === 'different'}
		{@const vacation = comparison.vacation}
		<p class="mt-2 flex gap-2 text-warn">
			<Icon name="alert" class="mt-0.5 size-4" />
			<span>The link is for {formatDateRange(comparison.link)}, but the vacation dates are {formatDateRange(vacation)}.</span>
		</p>
		<button type="button" {disabled} on:click={() => onLinkChange(withDates(link, vacation))} class={buttonClass}>
			Use the vacation dates in the link
		</button>
	{:else if comparison.kind === 'onlyVacation'}
		{@const vacation = comparison.vacation}
		{#if !unchecked}<p class="mt-2 text-muted">Without dates, only the listing itself is checked.</p>{/if}
		<button type="button" {disabled} on:click={() => onLinkChange(withDates(link, vacation))} class={buttonClass}>
			Add the vacation dates to the link
		</button>
	{:else if comparison.kind === 'onlyLink' && onUseAsVacationDates}
		{@const dates = comparison.link}
		<p class="mt-2 text-muted">The link is for {formatDateRange(dates)}.</p>
		<button type="button" {disabled} on:click={() => onUseAsVacationDates?.(dates)} class={buttonClass}>
			Use these as the vacation dates
		</button>
	{:else if comparison.kind === 'neither' && !unchecked}
		<p class="mt-2 text-muted">Pick dates on {siteName(link)} before copying the link to have availability checked.</p>
	{/if}
</div>
