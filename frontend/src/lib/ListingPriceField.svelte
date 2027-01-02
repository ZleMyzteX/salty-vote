<script lang="ts">
	import { onDestroy, tick, untrack } from 'svelte';
	import { getListingCheckApi } from '$lib/apiHelpers';
	import { createInstantCheck, usablePrice, type CheckState } from '$lib/instantCheck';
	import ListingStatus from '$lib/listing/ListingStatus.svelte';
	import { checkTarget } from '$lib/listingDates';
	import { siteName, siteOf } from '$lib/listingSite';
	import { formatEuro, guestsKnown, samePrice, sitePriceText } from '$lib/priceCheck';
	import Icon from '$lib/ui/Icon.svelte';
	import type { OptionAvailabilityDto } from '../generated/models';

	/**
	 * The price input for the listing. Checks the form's link on its website when it changes, shows the answer and fills in
	 * the price unless one was typed. Never holds up saving.
	 */
	let {
		link,
		price = $bindable(),
		savedAvailability,
		disabled = false
	}: {
		link: string;
		price: number;
		/** What is already known about the link the form opens with */
		savedAvailability?: OptionAvailabilityDto;
		disabled?: boolean;
	} = $props();

	const id = $props.id();
	let input: HTMLInputElement;

	// Only the values the form opens with count; later ones arrive through setLink
	const check = untrack(() =>
		createInstantCheck({
			initialLink: link,
			initialAvailability: savedAvailability,
			targetOf: checkTarget,
			check: (checkedLink, signal) =>
				getListingCheckApi().checkListing({ listingCheckRequestDto: { link: checkedLink } }, { signal }),
			onState: (state) => (current = state),
			getPrice: () => price,
			setPrice,
			mayFill: () => !disabled
		})
	);
	let current = $state.raw<CheckState>(check.initialState);

	const availability = $derived(current.kind === 'answered' ? current.availability : undefined);
	const sitePrice = $derived(usablePrice(current));
	const site = $derived(siteName(link));

	$effect(() => {
		const newLink = link;
		// Also reads and writes the price, which must not trigger this again
		untrack(() => check.setLink(newLink));
	});
	onDestroy(() => check.close());

	async function setPrice(value: number) {
		price = value;
		// Someone about to type in the empty field would otherwise append their digits to the filled in price
		if (document.activeElement !== input) return;
		await tick();
		input.select();
	}

	function useSitePrice() {
		// The button disappears, so its focus needs a new place
		input.focus();
		check.usePrice();
	}
</script>

<div>
	<label class="block">
		<span class="field-label">{siteOf(link)?.name ?? 'Listing'} price (€)</span>
		<input
			bind:this={input}
			type="number"
			step="0.01"
			bind:value={price}
			oninput={(e) => check.priceTyped(e.currentTarget.validity.badInput)}
			placeholder="0.00"
			{disabled}
			aria-describedby="{id}-help"
			class="field"
		/>
	</label>
	<p id="{id}-help" class="mt-1.5 text-sm text-faint">What {site} charges for the stay, without travel</p>

	<!-- Always present, so screen readers announce an answer that appears later -->
	<div aria-live="polite" class="text-sm text-muted">
		{#if current.kind === 'checking'}
			<p class="mt-2 flex items-center gap-2"><Icon name="refresh" class="size-4 animate-spin" /> Checking on {site}…</p>
		{:else if current.kind === 'later'}
			<p class="mt-2 flex items-center gap-2"><Icon name="clock" /> Will be checked later</p>
		{:else if availability}
			<div class="mt-2 empty:hidden"><ListingStatus {availability} {link} /></div>
			{#if availability.status === 'UNREACHABLE'}
				<p class="mt-1">It will be checked again later.</p>
			{/if}
			{#if availability.price}
				<p class="mt-1">
					{sitePriceText(siteName(link), availability.price)}{#if !guestsKnown(availability.price)}. Pick the guests on {site} before
						copying the link.{/if}
				</p>
			{/if}
		{/if}
	</div>
	{#if sitePrice !== null && !samePrice(price, sitePrice)}
		<button type="button" {disabled} onclick={useSitePrice} class="link inline-flex min-h-11 items-center text-left text-sm disabled:opacity-50">
			Use {site}'s price ({formatEuro(sitePrice)})
		</button>
	{/if}
</div>
