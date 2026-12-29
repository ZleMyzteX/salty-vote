<script lang="ts">
	import { emptyOptionValues, inputClass, validateOptionValues, type OptionFormValues } from '$lib/optionForm';
	import LinkDatesHint from '$lib/LinkDatesHint.svelte';
	import type { StayDates } from '$lib/listingDates';
	import LocationEditor from '$lib/map/LocationEditor.svelte';
	import { countryName, routeHours } from '$lib/map/travel';
	import type { OptionLocationDto } from '../generated/models';

	export let initial: OptionFormValues = emptyOptionValues();
	export let title = '';
	export let submitLabel = 'Save';
	export let submitting = false;
	export let error = '';
	export let onSubmit: (values: OptionFormValues) => void;
	export let onCancel: (() => void) | null = null;
	// The saved location with its computed route, for the "use estimate" buttons
	export let savedLocation: OptionLocationDto | undefined = undefined;
	// The vote's vacation dates, to compare them with the dates in the link
	export let vacationDates: StayDates | null = null;

	// Local copy so cancelling never mutates the caller's data
	let values: OptionFormValues = { ...initial };
	let validationError = '';

	$: shownError = validationError || error;

	// The route belongs to the saved location; once the user moves it, the estimate is stale
	$: estimatedHours =
		savedLocation &&
		values.location &&
		savedLocation.latitude === values.location.latitude &&
		savedLocation.longitude === values.location.longitude
			? routeHours(savedLocation)
			: null;
	$: estimatedCountry = countryName(values.location?.countryCode);

	function handleSubmit() {
		validationError = validateOptionValues(values) ?? '';
		if (validationError) return;
		onSubmit({ ...values });
	}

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
			<label class="block">
				<span class="mb-2 block text-sm font-semibold text-gray-300">Airbnb Link *</span>
				<input type="url" bind:value={values.airbnbLink} placeholder="https://www.airbnb.com/..." class={inputClass} />
			</label>
			<LinkDatesHint
				link={values.airbnbLink}
				{vacationDates}
				disabled={submitting}
				onLinkChange={(link) => (values.airbnbLink = link)}
			/>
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

		<div class="md:col-span-2 rounded-xl border border-gray-600 bg-gray-800/40 p-3">
			<h4 class="mb-2 text-sm font-semibold text-gray-300">Location</h4>
			<LocationEditor location={values.location} onChange={(location) => (values.location = location)} />
		</div>

		<div>
			<label class="mb-2 block text-sm font-semibold text-gray-300">Country</label>
			<input type="text" bind:value={values.country} placeholder="e.g., USA" class={inputClass} />
			{#if estimatedCountry && estimatedCountry !== values.country}
				<button
					type="button"
					on:click={() => (values.country = estimatedCountry!)}
					class="mt-1 text-xs text-blue-400 hover:text-blue-300"
				>
					Use “{estimatedCountry}” from the location
				</button>
			{/if}
		</div>

		<div>
			<label class="mb-2 block text-sm font-semibold text-gray-300">Travel Time (hours)</label>
			<input type="number" bind:value={values.travelTime} placeholder="0" class={inputClass} />
			{#if estimatedHours != null && estimatedHours !== values.travelTime}
				<button
					type="button"
					on:click={() => (values.travelTime = estimatedHours!)}
					class="mt-1 text-xs text-blue-400 hover:text-blue-300"
					title="Driving time without breaks; your own estimate may include flights or stops"
				>
					Use driving estimate ({estimatedHours} h)
				</button>
			{/if}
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
