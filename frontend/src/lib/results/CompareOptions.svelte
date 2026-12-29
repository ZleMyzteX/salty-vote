<script lang="ts">
	import type { Listing } from '$lib/listing/listing';
	import ListingPrice from '$lib/listing/ListingPrice.svelte';
	import ListingStatus from '$lib/listing/ListingStatus.svelte';
	import type { LightboxPicture } from '$lib/ui/pictureViewer.svelte';
	import Tooltip from '$lib/ui/Tooltip.svelte';
	import type { Analysis, OptionMetrics } from './analysis';
	import OptionThumb from './OptionThumb.svelte';
	import ScoreBar from './ScoreBar.svelte';

	/** Every number of every option: a table on wide screens, one block per option on narrow ones. */
	let { analysis, options, gallery }: { analysis: Analysis; options: Listing[]; gallery: LightboxPicture[] } = $props();

	const count = $derived(analysis.metrics.length);
	const optionOf = (id: number) => options.find((o) => o.id === id);

	interface Column {
		label: string;
		explanation: string;
		value: (m: OptionMetrics) => string;
		detail?: (m: OptionMetrics) => string;
	}

	const satisfaction = $derived({
		label: 'Average satisfaction',
		explanation: `Average place as a percentage. 100% means everyone ranked it first, ${(100 / count).toFixed(0)}% means everyone ranked it last.`
	});

	function share(label: string, explanation: string, percent: (m: OptionMetrics) => number): Column {
		return {
			label,
			explanation,
			value: (m) => `${percent(m).toFixed(1)}%`,
			detail: (m) => `${Math.round((percent(m) / 100) * analysis.voters)} of ${analysis.voters}`
		};
	}

	const columns = $derived<Column[]>([
		share('First choice', 'Share of people who ranked it first.', (m) => m.topChoice),
		share('Top 3', 'Share of people who ranked it among their first three.', (m) => m.highSatisfaction),
		share('Approval', `Share of people who ranked it in the top half, here place ${Math.ceil(count / 2)} or better.`, (m) => m.approvalScore),
		{
			label: 'Borda points',
			explanation: `Each person gives ${count - 1} points to their first place, one less for each place after it, and 0 to their last.`,
			value: (m) => String(m.borda)
		},
		{
			label: 'Head-to-head',
			explanation: 'How many of the other options it beats when only the two are compared.',
			value: (m) => `${m.condorcetWins} of ${count - 1}`
		},
		share('Bottom 3', 'Share of people who ranked it among their last three. Lower is better.', (m) => m.lowSatisfaction)
	]);

	const explained = 'underline decoration-faint decoration-dotted underline-offset-4';
</script>

<!-- Not a table on narrow screens: eight columns do not fit, and scrolling sideways would part numbers from names -->
<ul class="card divide-y divide-line lg:hidden">
	{#each analysis.metrics as metric (metric.optionId)}
		{@const option = optionOf(metric.optionId)}
		<li class="p-4">
			<div class="flex items-start gap-3">
				<OptionThumb {option} {gallery} class="h-14 w-20" />
				<div class="min-w-0">
					<h3 class="text-base leading-snug font-semibold break-words">{metric.label}</h3>
					<ListingStatus availability={option?.availability} link={option?.data?.airbnbLink} compact />
					{#if option}<div class="text-sm text-muted empty:hidden"><ListingPrice {option} /></div>{/if}
				</div>
			</div>
			<div class="mt-2">
				<Tooltip class="flex min-h-11 w-full items-center justify-between gap-3">
					<span class="text-sm text-muted {explained}">{satisfaction.label}</span>
					<span class="font-semibold tabular-nums">{metric.averageSatisfaction.toFixed(1)}%</span>
					{#snippet content()}{satisfaction.explanation}{/snippet}
				</Tooltip>
				<ScoreBar percent={metric.averageSatisfaction} />
			</div>
			<div class="mt-3 grid grid-cols-3 gap-x-3 gap-y-2 sm:grid-cols-6">
				{#each columns as column}
					<Tooltip class="flex min-h-11 flex-col">
						<span class="text-xs text-muted {explained}">{column.label}</span>
						<span class="mt-1 text-sm font-semibold tabular-nums">{column.value(metric)}</span>
						{#if column.detail}<span class="text-xs text-faint tabular-nums">{column.detail(metric)}</span>{/if}
						{#snippet content()}{column.explanation}{/snippet}
					</Tooltip>
				{/each}
			</div>
		</li>
	{/each}
</ul>

<div class="card hidden px-5 py-2 lg:block">
	<table class="w-full text-sm">
		<thead>
			<tr class="border-b border-line text-left text-xs text-muted">
				<th scope="col" class="py-3 font-medium">Option</th>
				<th scope="col" class="w-52 py-3 pr-4 pl-6 font-medium">
					<Tooltip class={explained}>{satisfaction.label}{#snippet content()}{satisfaction.explanation}{/snippet}</Tooltip>
				</th>
				{#each columns as column}
					<th scope="col" class="py-3 pl-4 text-right font-medium whitespace-nowrap">
						<Tooltip class={explained}>{column.label}{#snippet content()}{column.explanation}{/snippet}</Tooltip>
					</th>
				{/each}
			</tr>
		</thead>
		<tbody class="divide-y divide-line">
			{#each analysis.metrics as metric (metric.optionId)}
				{@const option = optionOf(metric.optionId)}
				<tr class="align-middle">
					<th scope="row" class="py-3 text-left font-normal">
						<div class="flex items-center gap-3">
							<OptionThumb {option} {gallery} class="h-14 w-20" />
							<div class="min-w-0">
								<span class="line-clamp-3 text-base leading-snug font-semibold break-words">{metric.label}</span>
								<ListingStatus availability={option?.availability} link={option?.data?.airbnbLink} compact />
								{#if option}<div class="text-sm text-muted empty:hidden"><ListingPrice {option} /></div>{/if}
							</div>
						</div>
					</th>
					<td class="py-3 pr-4 pl-6">
						<div class="flex items-center gap-3">
							<ScoreBar percent={metric.averageSatisfaction} class="h-2 flex-1" />
							<span class="w-14 text-right font-semibold tabular-nums">{metric.averageSatisfaction.toFixed(1)}%</span>
						</div>
					</td>
					{#each columns as column}
						<td class="py-3 pl-4 text-right whitespace-nowrap tabular-nums">
							{column.value(metric)}
							{#if column.detail}<span class="block text-xs text-faint">{column.detail(metric)}</span>{/if}
						</td>
					{/each}
				</tr>
			{/each}
		</tbody>
	</table>
</div>
