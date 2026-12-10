<script lang="ts">
	import { DRIVE_BAND_COLOURS, DRIVE_BAND_LABELS, SELECTED_COLOUR, type DriveBand } from './travel';

	export let originName: string;

	const bands = Object.keys(DRIVE_BAND_COLOURS) as DriveBand[];
</script>

<div class="mt-2 flex flex-wrap gap-3 text-xs text-gray-400">
	<span>🏠 {originName}</span>
	{#each bands as band}
		<span class="flex items-center gap-1">
			<span class="inline-block h-3 w-3 rounded-full" style="background: {DRIVE_BAND_COLOURS[band]}"></span>
			{DRIVE_BAND_LABELS[band]}
		</span>
	{/each}
	<span class="flex items-center gap-1">
		<span class="inline-block h-3 w-3 rounded-full border-2 border-white" style="background: {SELECTED_COLOUR}"></span>
		Selected
	</span>
</div>
