<script lang="ts">
	import Icon from '$lib/ui/Icon.svelte';
	import { compareLinkDates, formatDateRange, type StayDates } from '$lib/listingDates';

	export let link: string | undefined;
	export let vacationDates: StayDates | null;

	$: comparison = compareLinkDates(link ?? '', vacationDates);
</script>

{#if comparison.kind === 'different'}
	<p class="flex gap-2 text-sm text-warn">
		<Icon name="alert" class="mt-0.5 size-4" />
		<span>Dates differ: link {formatDateRange(comparison.link)}, vacation {formatDateRange(comparison.vacation)}</span>
	</p>
{/if}
