<script lang="ts">
	import Tooltip from '$lib/ui/Tooltip.svelte';
	import type { Analysis } from './analysis';

	/** Every option against every other. Columns are numbered like the rows, because names do not fit above them. */
	let { analysis }: { analysis: Analysis } = $props();

	const options = $derived(analysis.metrics);
	const prefer = (a: number, b: number) => analysis.preferences.get(a)?.get(b) ?? 0;
</script>

<!-- relative: otherwise the hidden texts for screen readers widen the page instead of scrolling along -->
<div class="relative overflow-x-auto">
	<table class="w-full text-sm">
		<caption class="sr-only">Head-to-head results of every option against every other</caption>
		<thead>
			<tr class="border-b border-line text-xs text-muted">
				<th scope="col" class="sticky left-0 bg-surface py-2 pr-3 text-left font-medium">Row against column</th>
				{#each options as column, index}
					<th scope="col" class="min-w-11 p-1 text-center font-medium">
						<Tooltip class="min-h-8 px-3 tabular-nums underline decoration-faint decoration-dotted underline-offset-4">
							{index + 1}<span class="sr-only"> {column.label}</span>
							{#snippet content()}{column.label}{/snippet}
						</Tooltip>
					</th>
				{/each}
			</tr>
		</thead>
		<tbody class="divide-y divide-line">
			{#each options as row, index (row.optionId)}
				<tr>
					<th scope="row" class="sticky left-0 w-2/5 max-w-48 bg-surface py-2.5 pr-3 text-left font-medium">
						<span class="flex gap-2">
							<span class="text-muted tabular-nums">{index + 1}</span>
							<span class="line-clamp-2 break-words">{row.label}</span>
						</span>
					</th>
					{#each options as column (column.optionId)}
						{@const won = prefer(row.optionId, column.optionId)}
						{@const lost = prefer(column.optionId, row.optionId)}
						<td class="p-1 text-center tabular-nums">
							{#if row !== column}
								<span class="block rounded-md py-1.5 {won > lost ? 'bg-accent/15 font-semibold' : 'text-muted'}">
									{won}–{lost}<span class="sr-only">, {won > lost ? 'wins' : won < lost ? 'loses' : 'tie'}</span>
								</span>
							{/if}
						</td>
					{/each}
				</tr>
			{/each}
		</tbody>
	</table>
</div>
<p class="mt-3 text-sm text-muted">
	The first number counts the people who prefer the option in the row, the second those who prefer the one in the column. Shaded: the row wins.
</p>
