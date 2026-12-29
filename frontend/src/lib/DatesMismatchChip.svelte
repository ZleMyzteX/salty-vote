<script lang="ts">
	import { compareLinkDates, formatDateRange, type StayDates } from '$lib/listingDates';

	export let link: string | undefined;
	export let vacationDates: StayDates | null;

	$: comparison = compareLinkDates(link ?? '', vacationDates);
</script>

{#if comparison.kind === 'different'}
	<span class="my-1 inline-block rounded-lg border border-amber-600 bg-amber-900/30 px-2 py-0.5 text-xs font-medium text-amber-300">
		⚠️ Dates differ: link {formatDateRange(comparison.link)}, vacation {formatDateRange(comparison.vacation)}
	</span>
{/if}
