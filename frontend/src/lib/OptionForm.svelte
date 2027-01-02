<script lang="ts">
	import { emptyOptionValues, validateOptionValues, type OptionFormValues } from '$lib/optionForm';
	import CoverPictureField from '$lib/CoverPictureField.svelte';
	import type { SavedPicture } from '$lib/coverPicture';
	import ListingPriceField from '$lib/ListingPriceField.svelte';
	import LinkDatesHint from '$lib/LinkDatesHint.svelte';
	import type { StayDates } from '$lib/listingDates';
	import LocationEditor from '$lib/map/LocationEditor.svelte';
	import { countryName, routeHours } from '$lib/map/travel';
	import type { OptionAvailabilityDto, OptionLocationDto } from '../generated/models';

	export let initial: OptionFormValues = emptyOptionValues();
	export let title = '';
	export let submitLabel = 'Save';
	export let submitting = false;
	export let error = '';
	export let onSubmit: (values: OptionFormValues) => void;
	export let onCancel: (() => void) | null = null;
	// The saved location with its computed route, for the "use estimate" buttons
	export let savedLocation: OptionLocationDto | undefined = undefined;
	// What is already known about the saved link, which is not checked again
	export let savedAvailability: OptionAvailabilityDto | undefined = undefined;
	// The picture the saved option shows
	export let savedPicture: SavedPicture | null = null;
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

	const estimateClass = 'link inline-flex min-h-11 items-center text-left text-sm';
</script>

<!-- Sized by its container: the same form sits in narrow side columns and in wide cards -->
<div class="@container space-y-5">
	{#if title}<h3 class="text-lg font-semibold">{title}</h3>{/if}

	<div class="space-y-4">
		<label class="block">
			<span class="field-label">Label *</span>
			<input type="text" bind:value={values.label} placeholder="e.g. Beach house in Malibu" class="field" />
		</label>
		<div>
			<label class="block">
				<span class="field-label">Listing link *</span>
				<input type="url" bind:value={values.airbnbLink} placeholder="Airbnb, Novasol or Booking.com link" class="field" />
			</label>
			<LinkDatesHint
				link={values.airbnbLink}
				{vacationDates}
				disabled={submitting}
				onLinkChange={(link) => (values.airbnbLink = link)}
			/>
		</div>
	</div>

	<div class="border-t border-line pt-5">
		<h4 class="mb-3 font-semibold">Cover picture</h4>
		<CoverPictureField bind:draft={values.picture} saved={savedPicture} disabled={submitting} />
	</div>

	<div class="border-t border-line pt-5">
		<h4 class="mb-3 font-semibold">Price and journey</h4>
		<div class="grid gap-4 @md:grid-cols-2">
			<ListingPriceField
				link={values.airbnbLink}
				bind:price={values.airbnbPrice}
				{savedAvailability}
				disabled={submitting}
			/>
			<label class="block">
				<span class="field-label">Total price per person (€)</span>
				<input type="number" step="0.01" bind:value={values.totalPrice} placeholder="0.00" class="field" />
			</label>
			<div>
				<label class="block">
					<span class="field-label">Country</span>
					<input type="text" bind:value={values.country} placeholder="e.g. USA" class="field" />
				</label>
				{#if estimatedCountry && estimatedCountry !== values.country}
					<button type="button" on:click={() => (values.country = estimatedCountry!)} class={estimateClass}>
						Use “{estimatedCountry}” from the location
					</button>
				{/if}
			</div>
			<div>
				<label class="block">
					<span class="field-label">Travel time (hours)</span>
					<input type="number" bind:value={values.travelTime} placeholder="0" class="field" />
				</label>
				{#if estimatedHours != null && estimatedHours !== values.travelTime}
					<button
						type="button"
						on:click={() => (values.travelTime = estimatedHours!)}
						class={estimateClass}
						title="Driving time without breaks; your own estimate may include flights or stops"
					>
						Use driving estimate ({estimatedHours} h)
					</button>
				{/if}
			</div>
		</div>
		<label class="mt-2 inline-flex min-h-11 items-center gap-3 text-sm">
			<input type="checkbox" bind:checked={values.flightNeeded} class="checkbox" />
			Flight needed
		</label>
	</div>

	<div class="space-y-4 border-t border-line pt-5">
		<h4 class="mb-3 font-semibold">Notes</h4>
		<label class="block">
			<span class="field-label">Description</span>
			<textarea bind:value={values.description} placeholder="Additional details" rows="2" class="field"></textarea>
		</label>
		<label class="block">
			<span class="field-label">Benefits</span>
			<textarea bind:value={values.benefits} placeholder="What are the advantages?" rows="2" class="field"></textarea>
		</label>
		<label class="block">
			<span class="field-label">Disadvantages</span>
			<textarea bind:value={values.disadvantages} placeholder="What are the downsides?" rows="2" class="field"></textarea>
		</label>
	</div>

	<div class="border-t border-line pt-5">
		<h4 class="mb-3 font-semibold">Location</h4>
		<LocationEditor location={values.location} onChange={(location) => (values.location = location)} />
	</div>

	<div class="space-y-3 border-t border-line pt-5">
		<!-- Next to the button, so it is visible at the end of the long form -->
		{#if shownError}<p role="alert" class="note note-bad">{shownError}</p>{/if}
		<div class="flex flex-wrap gap-2">
			<button type="button" on:click={handleSubmit} disabled={submitting} class="btn btn-primary">
				{submitting ? 'Saving…' : submitLabel}
			</button>
			{#if onCancel}
				<button type="button" on:click={onCancel} disabled={submitting} class="btn btn-quiet">Cancel</button>
			{/if}
		</div>
	</div>
</div>
