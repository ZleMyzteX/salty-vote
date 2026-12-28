<script lang="ts">
	import { formatDateRange, linkDates } from '$lib/listingDates';
	import type { OptionAvailabilityDto, OptionAvailabilityDtoStatusEnum } from '../generated/models';

	// Missing when the server has nothing to show, then there is no dot
	export let availability: OptionAvailabilityDto | undefined;
	export let link: string | undefined = undefined;

	interface Display {
		dotClass: string;
		description: string;
		// Red also gets visible text, so the colour is never the only signal
		text?: string;
	}

	function displayOf(status: OptionAvailabilityDtoStatusEnum, stay: string): Display | null {
		switch (status) {
			case 'FREE':
				return { dotClass: 'bg-green-500', description: `Free for ${stay}` };
			case 'LISTED':
				return { dotClass: 'bg-green-500', description: 'Listing is online, but no dates were checked' };
			case 'BOOKED':
				return { dotClass: 'bg-red-500', description: `Booked for ${stay}`, text: 'Booked' };
			case 'NOT_BOOKABLE':
				return {
					dotClass: 'bg-red-500',
					description: `Not bookable for ${stay}: ruled out by the minimum or maximum stay, or by the arrival or departure day`,
					text: 'Not bookable for these dates'
				};
			case 'GONE':
				return { dotClass: 'bg-red-500', description: 'No longer on Airbnb', text: 'No longer on Airbnb' };
			case 'UNREACHABLE':
				return { dotClass: 'bg-yellow-400', description: `No reliable answer from the website for ${stay}` };
			default:
				// A status that a newer server knows and this page does not
				return null;
		}
	}

	$: dates = link ? linkDates(link) : null;
	// Share links can lead to dates that are not in the link itself
	$: display = availability ? displayOf(availability.status, dates ? formatDateRange(dates) : 'the dates of the link') : null;
	// An instant, not a calendar day, so the local time zone is right
	$: checkedDay = availability?.checkedAt.toLocaleDateString('en-GB', { day: 'numeric', month: 'short' });
	$: label = display ? `${display.description} · checked ${checkedDay}` : '';
</script>

{#if display}
	<!-- One image for screen readers: the label already contains the visible text -->
	<span role="img" aria-label={label} title={label} class="inline-flex min-h-6 min-w-0 items-center gap-1.5 sm:min-h-7">
		<span class="h-2.5 w-2.5 shrink-0 rounded-full {display.dotClass}"></span>
		{#if display.text}
			<span class="min-w-0 text-xs font-semibold text-red-400">{display.text}</span>
		{/if}
	</span>
{/if}
