<script lang="ts">
	import { DRIVE_BAND_COLOURS, DRIVE_BAND_LABELS, SELECTED_COLOUR, type DriveBand } from './travel';

	export let originName: string;

	const bands = Object.keys(DRIVE_BAND_COLOURS) as DriveBand[];
</script>

<div class="mt-3 flex flex-wrap gap-x-4 gap-y-1.5 text-xs text-muted">
	<!-- Looks like the origin marker of ListingMap -->
	<span class="flex items-center gap-1.5">
		<span class="size-3 rounded-[3px] border-3 border-ink"></span>
		{originName}
	</span>
	{#each bands as band}
		<span class="flex items-center gap-1.5">
			<span class="size-3 rounded-full" style="background: {DRIVE_BAND_COLOURS[band]}"></span>
			{DRIVE_BAND_LABELS[band]}
		</span>
	{/each}
	<span class="flex items-center gap-1.5">
		<span class="size-3 rounded-full border-2 border-ink" style="background: {SELECTED_COLOUR}"></span>
		Selected
	</span>
</div>
