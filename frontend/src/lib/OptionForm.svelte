<script lang="ts">
	import { emptyOptionValues, validateOptionValues, type OptionFormValues } from '$lib/optionForm';

	export let initial: OptionFormValues = emptyOptionValues();
	export let title = '';
	export let submitLabel = 'Save';
	export let submitting = false;
	export let error = '';
	export let onSubmit: (values: OptionFormValues) => void;
	export let onCancel: (() => void) | null = null;

	// Local copy so cancelling never mutates the caller's data
	let values: OptionFormValues = { ...initial };
	let validationError = '';

	$: shownError = validationError || error;

	function handleSubmit() {
		validationError = validateOptionValues(values) ?? '';
		if (validationError) return;
		onSubmit({ ...values });
	}

	const inputClass =
		'w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50';
</script>

<div>
	{#if title}
		<h3 class="mb-4 font-semibold text-white">{title}</h3>
	{/if}

	{#if shownError}
		<div class="mb-4 rounded-xl border-2 border-red-800 bg-red-900/30 p-3 text-center backdrop-blur-sm">
			<p class="text-sm font-semibold text-red-400">{shownError}</p>
		</div>
	{/if}

	<div class="grid gap-4 md:grid-cols-2">
		<div class="md:col-span-2">
			<label class="mb-2 block text-sm font-semibold text-gray-300">Label *</label>
			<input type="text" bind:value={values.label} placeholder="e.g., Beach House in Malibu" class={inputClass} />
		</div>

		<div class="md:col-span-2">
			<label class="mb-2 block text-sm font-semibold text-gray-300">Airbnb Link *</label>
			<input type="url" bind:value={values.airbnbLink} placeholder="https://www.airbnb.com/..." class={inputClass} />
		</div>

		<div class="md:col-span-2">
			<label class="mb-2 block text-sm font-semibold text-gray-300">Description</label>
			<textarea bind:value={values.description} placeholder="Additional details..." rows="2" class={inputClass}></textarea>
		</div>

		<div class="md:col-span-2">
			<label class="mb-2 block text-sm font-semibold text-gray-300">Benefits</label>
			<textarea bind:value={values.benefits} placeholder="What are the advantages?" rows="2" class={inputClass}></textarea>
		</div>

		<div class="md:col-span-2">
			<label class="mb-2 block text-sm font-semibold text-gray-300">Disadvantages</label>
			<textarea bind:value={values.disadvantages} placeholder="What are the downsides?" rows="2" class={inputClass}></textarea>
		</div>

		<div>
			<label class="mb-2 block text-sm font-semibold text-gray-300">Country</label>
			<input type="text" bind:value={values.country} placeholder="e.g., USA" class={inputClass} />
		</div>

		<div>
			<label class="mb-2 block text-sm font-semibold text-gray-300">Travel Time (hours)</label>
			<input type="number" bind:value={values.travelTime} placeholder="0" class={inputClass} />
		</div>

		<div class="flex items-center">
			<label class="flex cursor-pointer items-center">
				<input
					type="checkbox"
					bind:checked={values.flightNeeded}
					class="h-4 w-4 cursor-pointer rounded border-gray-600 bg-gray-700 text-blue-600 focus:ring-2 focus:ring-blue-500"
				/>
				<span class="ml-3 text-sm font-medium text-gray-300">Flight needed</span>
			</label>
		</div>

		<div>
			<label class="mb-2 block text-sm font-semibold text-gray-300">Airbnb Price (€)</label>
			<input type="number" step="0.01" bind:value={values.airbnbPrice} placeholder="0.00" class={inputClass} />
		</div>

		<div>
			<label class="mb-2 block text-sm font-semibold text-gray-300">Total Price Per Person (€)</label>
			<input type="number" step="0.01" bind:value={values.totalPrice} placeholder="0.00" class={inputClass} />
		</div>
	</div>

	<div class="mt-4 flex gap-2">
		<button
			type="button"
			on:click={handleSubmit}
			disabled={submitting}
			class="flex-1 rounded-xl bg-gradient-to-r from-blue-600 to-blue-700 px-4 py-2 font-bold text-white shadow-lg transition-all duration-300 hover:scale-105 hover:shadow-blue-500/50 disabled:opacity-50 disabled:hover:scale-100"
		>
			{submitting ? 'Saving...' : submitLabel}
		</button>
		{#if onCancel}
			<button
				type="button"
				on:click={onCancel}
				disabled={submitting}
				class="rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 font-semibold text-white backdrop-blur-sm transition-all duration-300 hover:border-gray-500 hover:bg-gray-600/50 disabled:opacity-50"
			>
				Cancel
			</button>
		{/if}
	</div>
</div>
