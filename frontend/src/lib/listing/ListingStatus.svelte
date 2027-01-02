<script lang="ts">
	import { formatDateRange, linkDates, type StayDates } from '$lib/listingDates';
	import { sentenceStart, siteName, siteOf } from '$lib/listingSite';
	import { formatMoment, timeAgo } from '$lib/time';
	import Tooltip from '$lib/ui/Tooltip.svelte';
	import type { OptionAvailabilityDto, OptionAvailabilityDtoStatusEnum } from '../../generated/models';

	/** Availability as dot and words, explained on hover, focus and tap. Nothing when the server has nothing to show. */
	let {
		availability,
		link,
		compact = false
	}: {
		availability: OptionAvailabilityDto | undefined;
		link?: string;
		/** Leaves out the time of the last check, for tight rows; the tooltip still has it */
		compact?: boolean;
	} = $props();

	interface Display {
		dot: string;
		text: string;
		explanation: string;
	}

	function displayOf(status: OptionAvailabilityDtoStatusEnum, dates: StayDates | null): Display | null {
		// Share links can lead to dates that are not in the link itself
		const stay = dates ? formatDateRange(dates) : 'the dates of the link';
		const site = siteName(link);
		switch (status) {
			case 'FREE':
				return { dot: 'bg-good', text: 'Available', explanation: `Free for ${stay}.` };
			case 'LISTED':
				return {
					dot: 'bg-good',
					text: 'Online, dates not checked',
					explanation: 'The listing is online, but its link has no dates, so we cannot tell whether it is free.'
				};
			case 'BOOKED':
				return { dot: 'bg-bad', text: 'Booked', explanation: `Already booked for ${stay}.` };
			case 'NOT_BOOKABLE':
				return {
					dot: 'bg-bad',
					text: 'Not bookable for these dates',
					explanation:
						siteOf(link)?.id === 'novasol'
							? `Not bookable for ${stay}: ruled out by the minimum or maximum stay, by the arrival or departure day, or because pets are not allowed.`
							: `Not bookable for ${stay}: ruled out by the minimum or maximum stay, or by the arrival or departure day.`
				};
			case 'GONE':
				return { dot: 'bg-bad', text: `No longer on ${site}`, explanation: `The listing was removed from ${site}.` };
			case 'UNREACHABLE':
				return {
					dot: 'bg-warn',
					text: 'Could not be checked',
					explanation: `${sentenceStart(site)} gave no answer${dates ? ` for ${stay}` : ''}.`
				};
			default:
				// A status that a newer server knows and this page does not
				return null;
		}
	}

	const display = $derived(availability ? displayOf(availability.status, link ? linkDates(link) : null) : null);
</script>

{#if display && availability}
	{@const checkedAt = availability.checkedAt}
	<Tooltip class="inline-flex min-h-6 items-baseline gap-2 text-sm">
		<span class="size-2.5 shrink-0 rounded-full {display.dot}"></span>
		<span>
			<span class="font-medium text-ink">{display.text}</span>
			{#if !compact}<span class="text-muted"> · last check: {timeAgo(checkedAt)}</span>{/if}
		</span>
		{#snippet content()}
			{display.explanation}
			<span class="block text-muted">Last check: {formatMoment(checkedAt)} ({timeAgo(checkedAt)})</span>
		{/snippet}
	</Tooltip>
{/if}
