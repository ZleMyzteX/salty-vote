<script lang="ts">
	import { compareLinkDates, formatDateRange, withDates, type StayDates } from '$lib/listingDates';

	export let link: string;
	export let vacationDates: StayDates | null = null;
	export let disabled = false;
	export let onLinkChange: (link: string) => void;
	// Only where the vacation dates can be edited; without it, no hint is shown for this case
	export let onUseAsVacationDates: ((dates: StayDates) => void) | null = null;

	const buttonClass = 'text-blue-400 hover:text-blue-300 disabled:opacity-50';

	$: comparison = compareLinkDates(link, vacationDates);
</script>

<!-- Always present, so screen readers announce a hint that appears later -->
<div aria-live="polite" class="text-xs">
	{#if comparison.kind === 'same'}
		<p class="mt-1 text-gray-400">✓ Dates match</p>
	{:else if comparison.kind === 'different'}
		{@const vacation = comparison.vacation}
		<p class="mt-1 text-amber-400">
			⚠️ The link is for {formatDateRange(comparison.link)}, but the vacation dates are {formatDateRange(vacation)}.
		</p>
		<button type="button" {disabled} on:click={() => onLinkChange(withDates(link, vacation))} class="mt-1 {buttonClass}">
			Use the vacation dates in the link
		</button>
	{:else if comparison.kind === 'onlyVacation'}
		{@const vacation = comparison.vacation}
		<p class="mt-1 text-gray-400">Without dates, only the listing itself is checked.</p>
		<button type="button" {disabled} on:click={() => onLinkChange(withDates(link, vacation))} class="mt-1 {buttonClass}">
			Add the vacation dates to the link
		</button>
	{:else if comparison.kind === 'onlyLink' && onUseAsVacationDates}
		{@const dates = comparison.link}
		<p class="mt-1 text-gray-400">The link is for {formatDateRange(dates)}.</p>
		<button type="button" {disabled} on:click={() => onUseAsVacationDates?.(dates)} class="mt-1 {buttonClass}">
			Use these as the vacation dates
		</button>
	{:else if comparison.kind === 'neither'}
		<p class="mt-1 text-gray-400">Pick dates on Airbnb before copying the link to have availability checked.</p>
	{/if}
</div>
