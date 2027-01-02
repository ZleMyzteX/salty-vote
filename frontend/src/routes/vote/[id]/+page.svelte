<script lang="ts">
	import { goto } from '$app/navigation';
	import { page } from '$app/stores';
	import { onMount, tick } from 'svelte';
	import { flip } from 'svelte/animate';
	import { prefersReducedMotion } from 'svelte/motion';
	import { getEnrichedVoteApi, getVoteApi, getVoteSubmissionApi, handleApiError } from '$lib/apiHelpers';
	import ListingCard from '$lib/listing/ListingCard.svelte';
	import ListingFacts from '$lib/listing/ListingFacts.svelte';
	import ListingPhoto from '$lib/listing/ListingPhoto.svelte';
	import { listingPictures, listingUrl, savedPicture } from '$lib/listing/listing';
	import Icon from '$lib/ui/Icon.svelte';
	import PageHeader from '$lib/ui/PageHeader.svelte';
	import StateMessage from '$lib/ui/StateMessage.svelte';
	import OptionForm from '$lib/OptionForm.svelte';
	import { dateToIso, formatDateRange, toStayDates } from '$lib/listingDates';
	import { siteName } from '$lib/listingSite';
	import { saveCoverPicture } from '$lib/saveCoverPicture';
	import { optionToValues, toAddDto, toUpdateDto, type OptionFormValues } from '$lib/optionForm';
	import VoteMap from '$lib/map/VoteMap.svelte';
	import { DESKTOP_QUERY, routePoller, saveOptionLocation, travelOrigin } from '$lib/map/location';
	import type { AirbnbVoteOptionEnrichedDto, TravelOriginDto, VoteWithEnrichedAirbnbOptionsDto, VoteSubmissionDto, VoteSubmissionEntryDto } from '../../../generated/models';

	// Get vote ID from URL
	$: voteId = parseInt(String($page.params.id));

	// State
	let vote: VoteWithEnrichedAirbnbOptionsDto | null = null;
	$: vacationDates = toStayDates(dateToIso(vote?.vacationStart), dateToIso(vote?.vacationEnd));
	let loading = true;
	let error = '';
	let submitting = false;
	let submitError = '';
	let submitSuccess = false;

	// Voting state
	let selections: Set<number> = new Set(); // optionId for simple votes

	// Drag and drop state for ranking
	let draggedItem: number | null = null;
	let rankedOptions: number[] = []; // Array of option IDs in ranked order
	let newOptionIds: Set<number> = new Set(); // Track newly added options that user hasn't ranked yet

	// Rows instead of full cards, so a long ranking fits on a phone screen
	let compact = false;
	let rankedList: HTMLElement;
	let submitBar: HTMLElement;

	$: rankedListings = rankedOptions.flatMap((id) => vote?.options.find((o) => o.id === id) ?? []);
	$: gallery = listingPictures(vote?.voteType === 'RANKING' ? rankedListings : (vote?.options ?? []));

	// Touch dragging, only from the handle
	let touchedItem: number | null = null;
	let touchPoint: { x: number; y: number } | null = null;

	// Position editing state
	let editingPositionForOption: number | null = null;
	let positionInputValue: string = '';

	// Community entries: add / edit state
	let showAddEntry = false;
	let addingEntry = false;
	let addEntryError = '';
	let editingOptionId: number | null = null;
	let updatingEntry = false;
	let editEntryError = '';

	// Map: the option highlighted on the map and in the list
	let selectedOptionId: number | null = null;
	let mapOpen = false;
	let origin: TravelOriginDto | null = null;
	$: originName = origin?.name ?? 'the start';
	// Side by side with the options, where the map can use the full window height
	let desktop = false;
	// Each dot shows where its option currently stands in the ballot
	$: mapBadges = Object.fromEntries<string>(
		vote?.voteType === 'RANKING'
			? rankedOptions.map((id, index) => [id, String(index + 1)])
			: Array.from(selections, (id) => [id, '✓'])
	);

	onMount(() => {
		const query = window.matchMedia(DESKTOP_QUERY);
		// Crossing the breakpoint resets the map to that layout's default
		const update = () => (mapOpen = desktop = query.matches);
		update();
		query.addEventListener('change', update);
		loadVote();
		travelOrigin().then((o) => (origin = o)).catch(() => {});
		return () => query.removeEventListener('change', update);
	});

	$: selectedOption = vote?.options.find((o) => o.id === selectedOptionId);

	function selectOption(optionId: number) {
		selectedOptionId = optionId;
		// On mobile the map sheet shows the option, and the page stays where it was
		if (!desktop) return;
		document
			.querySelector(`[data-option-id="${optionId}"]`)
			?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
	}

	// From a travel chip: highlight the option on the map, opening the map if it is collapsed
	async function showOnMap(optionId: number) {
		selectedOptionId = optionId;
		mapOpen = true;
		if (!desktop) return;
		await tick();
		document.getElementById('vote-map')?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
	}

	// From the mobile map sheet: close it and go to the option's card
	async function showInList(optionId: number) {
		mapOpen = false;
		await tick();
		document.querySelector(`[data-option-id="${optionId}"]`)?.scrollIntoView({ behavior: 'smooth', block: 'center' });
	}

	async function startSetLocation(optionId: number) {
		if (!desktop) mapOpen = false;
		startEditEntry(optionId);
		await tick();
		document.querySelector(`[data-option-id="${optionId}"]`)?.scrollIntoView({ behavior: 'smooth' });
	}

	const refreshRoutesSoon = routePoller(async () => {
		await refreshOptions();
		return vote?.options;
	});

	async function loadVote() {
		loading = true;
		error = '';
		submitError = '';
		submitSuccess = false; // Clear success state when reloading

		try {
			const enrichedVoteApi = getEnrichedVoteApi();
			const submissionApi = getVoteSubmissionApi();

			vote = await enrichedVoteApi.getEnrichedAirbnbVote({ voteId });

			// Get all current option IDs from the vote
			const currentOptionIds = new Set(vote.options.map(o => o.id));

			// Try to load existing submission
			try {
				const existingSubmission = await submissionApi.getMySubmission({ voteId });

				// Populate existing selections/rankings
				if (vote.voteType === 'RANKING') {

					// Get previously ranked option IDs that still exist
					const previouslyRankedIds = new Set(
						existingSubmission.entries
							.filter(e => e.rank !== undefined)
							.map(e => e.optionId)
					);

					// Identify new options (in current vote but not in previous submission)
					const ownOptionIds = new Set(vote.options.filter(o => o.isMine).map(o => o.id));
					const unrankedIds = Array.from(currentOptionIds).filter(id => !previouslyRankedIds.has(id));
					newOptionIds = new Set(unrankedIds.filter(id => !ownOptionIds.has(id)));

					// Build ranked options list - filter out deleted entries, keep existing order
					const validPreviouslyRanked = existingSubmission.entries
						.filter(e => e.rank !== undefined && currentOptionIds.has(e.optionId))
						.sort((a, b) => (a.rank || 0) - (b.rank || 0))
						.map(e => e.optionId);

					// Append new options at the end (others' highlighted as NEW)
					rankedOptions = [...validPreviouslyRanked, ...unrankedIds];

				} else {
					// For simple votes, handle removed options gracefully
					existingSubmission.entries.forEach(entry => {
						if (entry.selected && currentOptionIds.has(entry.optionId)) {
							selections.add(entry.optionId);
						}
					});
					selections = selections; // Trigger reactivity
				}
			} catch {
				// No existing submission, that's fine
				newOptionIds = new Set(); // Reassign for reactivity
				if (vote.voteType === 'RANKING') {
					// Initialize with options in the order returned by backend (random/as-is)
					rankedOptions = vote.options.map(o => o.id);
				}
			}

		} catch (err) {
			error = await handleApiError(err);
		} finally {
			loading = false;
		}
	}

	/**
	 * Re-fetches the vote after adding/editing/deleting an entry without losing the
	 * in-progress ranking or selection: keeps the local order, drops deleted options
	 * and appends new ones at the end.
	 */
	async function refreshOptions() {
		if (!vote) return;

		const fresh = await getEnrichedVoteApi().getEnrichedAirbnbVote({ voteId });
		const freshIds = new Set(fresh.options.map(o => o.id));
		const knownIds = new Set(vote.options.map(o => o.id));

		// Keep the current display order (the backend shuffles on every fetch)
		const previousOrder = vote.options.map(o => o.id).filter(id => freshIds.has(id));
		const addedOptions = fresh.options.filter(o => !knownIds.has(o.id));
		const byId = new Map(fresh.options.map(o => [o.id, o]));
		fresh.options = [...previousOrder.map(id => byId.get(id)!), ...addedOptions];

		rankedOptions = [
			...rankedOptions.filter(id => freshIds.has(id)),
			...addedOptions.map(o => o.id).filter(id => !rankedOptions.includes(id))
		];
		newOptionIds = new Set([
			...Array.from(newOptionIds).filter(id => freshIds.has(id)),
			...addedOptions.filter(o => !o.isMine).map(o => o.id)
		]);
		selections = new Set(Array.from(selections).filter(id => freshIds.has(id)));

		vote = fresh;
	}

	async function handleAddEntry(values: OptionFormValues) {
		addingEntry = true;
		addEntryError = '';

		try {
			const created = await getVoteApi().addVoteOption({ voteId, airbnbVoteOptionDto: toAddDto(values) });
			if (created.optionId != null) await saveCoverPicture(voteId, created.optionId, values.picture);
			if (created.optionId != null && (await saveOptionLocation(voteId, created.optionId, null, values.location))) {
				refreshRoutesSoon();
			}
			await refreshOptions();
			showAddEntry = false;
		} catch (err) {
			addEntryError = await handleApiError(err);
		} finally {
			addingEntry = false;
		}
	}

	function startEditEntry(optionId: number) {
		editingOptionId = optionId;
		editEntryError = '';
		showAddEntry = false;
	}

	function cancelEditEntry() {
		editingOptionId = null;
		editEntryError = '';
	}

	async function handleUpdateEntry(values: OptionFormValues) {
		if (editingOptionId === null) return;

		updatingEntry = true;
		editEntryError = '';

		try {
			await getVoteApi().updateVoteOption({
				voteId,
				optionId: editingOptionId,
				updateVoteOptionDto: toUpdateDto(values)
			});
			await saveCoverPicture(voteId, editingOptionId, values.picture);
			const previous = vote?.options.find((o) => o.id === editingOptionId)?.location;
			if (await saveOptionLocation(voteId, editingOptionId, previous, values.location)) refreshRoutesSoon();
			await refreshOptions();
			cancelEditEntry();
		} catch (err) {
			editEntryError = await handleApiError(err);
			// The link may be saved although the location was not; the old one would keep its old dot
			await refreshOptions().catch(() => {});
		} finally {
			updatingEntry = false;
		}
	}

	async function handleDeleteEntry(optionId: number) {
		if (!confirm('Are you sure you want to delete this entry?')) {
			return;
		}

		try {
			await getVoteApi().deleteVoteOption({ voteId, optionId });
			await refreshOptions();
		} catch (err) {
			alert(await handleApiError(err));
		}
	}

	async function handleSubmit() {
		if (!vote) return;

		submitError = '';
		let entries: VoteSubmissionEntryDto[] = [];

		if (vote.voteType === 'RANKING') {
			// Validate that there are options to rank
			if (rankedOptions.length === 0) {
				submitError = 'There are no options to rank yet.';
				return;
			}

			// Create entries based on ranked order
			entries = rankedOptions.map((optionId, index) => ({
				optionId,
				rank: index + 1,
				selected: true
			}));
		} else {
			// Simple vote - just selected items
			entries = vote.options.map(option => ({
				optionId: option.id,
				selected: selections.has(option.id)
			}));

			// Validate that at least one option is selected
			if (entries.filter(e => e.selected).length === 0) {
				submitError = 'Please select at least one option.';
				return;
			}
		}

		submitting = true;

		try {
			const submissionApi = getVoteSubmissionApi();

			const submission: VoteSubmissionDto = {
				voteId,
				entries
			};

			await submissionApi.submitVote({ voteSubmissionDto: submission });

			submitSuccess = true;

			// Redirect after a short delay
			setTimeout(() => {
				goto(`/votes/${voteId}/results`);
			}, 120);

		} catch (err) {
			submitError = await handleApiError(err);
		} finally {
			submitting = false;
		}
	}

	function toggleSelection(optionId: number) {
		if (selections.has(optionId)) {
			selections.delete(optionId);
		} else {
			if (!vote?.allowMultiVote && selections.size > 0) {
				selections.clear();
			}
			selections.add(optionId);
		}
		selections = selections; // Trigger reactivity
		submitError = '';
	}

	/** Puts the option at this index; false if it is already there or the index does not exist. */
	function moveTo(optionId: number, index: number): boolean {
		const from = rankedOptions.indexOf(optionId);
		if (from === -1 || from === index || index < 0 || index >= rankedOptions.length) return false;
		const reordered = rankedOptions.filter((id) => id !== optionId);
		reordered.splice(index, 0, optionId);
		rankedOptions = reordered;
		return true;
	}

	function optionElement(optionId: number) {
		return document.querySelector<HTMLElement>(`[data-option-id="${optionId}"]`);
	}

	// Drag and drop handlers
	function handleDragStart(event: DragEvent, optionId: number) {
		// A link inside the card is dragged on its own
		if (event.target !== event.currentTarget) return;
		draggedItem = optionId;
		if (event.dataTransfer) {
			event.dataTransfer.effectAllowed = 'move';
			// Firefox starts no drag without data
			event.dataTransfer.setData('text/plain', '');
		}
	}

	function handleDragOver(event: DragEvent) {
		if (draggedItem === null) return;
		event.preventDefault();
		dragOnto(draggedItem, event.currentTarget as HTMLElement, event.clientY);
	}

	/**
	 * Takes the target's place as soon as the dragged card would then lie under the pointer.
	 * Swapping earlier makes cards of different heights jump back and forth.
	 */
	function dragOnto(optionId: number, target: HTMLElement, pointerY: number) {
		const targetIndex = rankedOptions.indexOf(Number(target.dataset.optionId));
		const height = optionElement(optionId)?.offsetHeight ?? 0;
		const { top, bottom } = target.getBoundingClientRect();
		const down = targetIndex > rankedOptions.indexOf(optionId);
		if (down ? pointerY >= bottom - height : pointerY <= top + height) moveTo(optionId, targetIndex);
	}

	function handleDragEnd() {
		draggedItem = null;
	}

	async function handleMove(event: Event, optionId: number, index: number) {
		const control = event.currentTarget as HTMLElement;
		const step = Math.abs(index - rankedOptions.indexOf(optionId)) === 1;
		if (!moveTo(optionId, index)) return;
		await tick();
		// Moving the card in the DOM drops the focus
		control.focus({ preventScroll: true });
		// Step by step the buttons stay in reach; after a jump to an end the next card is what matters
		if (step) keepInView(optionId);
	}

	function handleHandleKeydown(event: KeyboardEvent, optionId: number, index: number) {
		if (event.key !== 'ArrowUp' && event.key !== 'ArrowDown') return;
		event.preventDefault();
		handleMove(event, optionId, index + (event.key === 'ArrowUp' ? -1 : 1));
	}

	// Not scrollIntoView: it would see the card where the move animation starts
	function keepInView(optionId: number) {
		const card = optionElement(optionId);
		if (!card) return;
		const top = rankedList.getBoundingClientRect().top + card.offsetTop - 16;
		const overBottom = top + card.offsetHeight + 32 - (window.innerHeight - submitBar.offsetHeight);
		const by = overBottom > 0 ? overBottom : Math.min(top, 0);
		if (by) window.scrollBy({ top: by, behavior: prefersReducedMotion.current ? 'auto' : 'smooth' });
	}

	function startEditingPosition(optionId: number, currentIndex: number) {
		editingPositionForOption = optionId;
		positionInputValue = String(currentIndex + 1);
	}

	function handlePositionInput(event: Event) {
		const input = event.target as HTMLInputElement;
		// Only allow numeric characters
		const numericValue = input.value.replace(/[^0-9]/g, '');
		positionInputValue = numericValue;
		input.value = numericValue;
	}

	function handlePositionKeydown(event: KeyboardEvent, optionId: number) {
		if (event.key === 'Enter') {
			// Else the same key press would click the button that gets the focus
			event.preventDefault();
			applyPositionChange(optionId);
			focusPosition(optionId);
		} else if (event.key === 'Escape') {
			editingPositionForOption = null;
			positionInputValue = '';
			focusPosition(optionId);
		}
	}

	async function focusPosition(optionId: number) {
		await tick();
		optionElement(optionId)?.querySelector<HTMLElement>('[data-position]')?.focus({ preventScroll: true });
	}

	function selectContent(input: HTMLInputElement) {
		input.focus({ preventScroll: true });
		input.select();
	}

	function applyPositionChange(optionId: number) {
		const targetPosition = parseInt(positionInputValue);

		if (isNaN(targetPosition) || targetPosition < 1 || targetPosition > rankedOptions.length) {
			// Invalid position, cancel editing
			editingPositionForOption = null;
			positionInputValue = '';
			return;
		}

		moveTo(optionId, targetPosition - 1);
		editingPositionForOption = null;
		positionInputValue = '';
	}

	function handlePositionBlur(optionId: number) {
		// Small delay to allow click events to fire
		setTimeout(() => {
			if (editingPositionForOption === optionId) {
				applyPositionChange(optionId);
			}
		}, 150);
	}

	function handleHandleTouchStart(event: TouchEvent, optionId: number) {
		if (event.touches.length !== 1) return;
		touchedItem = optionId;
		draggedItem = optionId; // Show visual feedback
	}

	function handleTouchMove(event: TouchEvent) {
		if (touchedItem === null) return;

		event.preventDefault(); // Prevent scrolling while dragging

		const firstMove = touchPoint === null;
		touchPoint = { x: event.touches[0].clientX, y: event.touches[0].clientY };
		if (firstMove) followTouch();
	}

	// Runs every frame, because at the window's edge the list moves under a finger that rests
	function followTouch() {
		if (touchedItem === null || !touchPoint) return;
		const { x, y } = touchPoint;
		const lowerEdge = window.innerHeight - submitBar.offsetHeight - 40;
		if (y < 80) window.scrollBy({ top: -10, behavior: 'instant' });
		else if (y > lowerEdge) window.scrollBy({ top: 10, behavior: 'instant' });

		const target = document.elementsFromPoint(x, y).find((el) => el.hasAttribute('data-option-id'));
		if (target) dragOnto(touchedItem, target as HTMLElement, y);
		requestAnimationFrame(followTouch);
	}

	function handleTouchEnd() {
		touchedItem = null;
		draggedItem = null;
		touchPoint = null;
	}

	function openAddEntry() {
		showAddEntry = true;
		addEntryError = '';
		editingOptionId = null;
	}

	const moveClass = 'btn btn-quiet btn-icon aria-disabled:cursor-not-allowed aria-disabled:opacity-35';
</script>

{#snippet entryActions(option: AirbnbVoteOptionEnrichedDto)}
	{#if option.canEdit}
		<button type="button" on:click={() => startEditEntry(option.id)} class="btn btn-quiet btn-icon" aria-label="Edit {option.label}">
			<Icon name="edit" />
		</button>
		<button type="button" on:click={() => handleDeleteEntry(option.id)} class="btn btn-danger btn-icon" aria-label="Delete {option.label}">
			<Icon name="trash" />
		</button>
	{/if}
{/snippet}

{#snippet editForm(option: AirbnbVoteOptionEnrichedDto)}
	<div class="card border-accent p-4 sm:p-5">
		<OptionForm
			title="Edit your entry"
			submitLabel="Save"
			initial={optionToValues(option)}
			savedLocation={option.location}
			savedAvailability={option.availability}
			savedPicture={savedPicture(option)}
			{vacationDates}
			submitting={updatingEntry}
			error={editEntryError}
			onSubmit={handleUpdateEntry}
			onCancel={cancelEditEntry}
		/>
	</div>
{/snippet}

{#snippet position(option: AirbnbVoteOptionEnrichedDto, index: number)}
	{#if editingPositionForOption === option.id}
		<input
			type="text"
			inputmode="numeric"
			pattern="[0-9]*"
			value={positionInputValue}
			on:input={handlePositionInput}
			on:keydown={(e) => handlePositionKeydown(e, option.id)}
			on:blur={() => handlePositionBlur(option.id)}
			use:selectContent
			aria-label="New position of {option.label}, 1 to {rankedOptions.length}"
			class="size-12 shrink-0 rounded-xl border-2 border-accent bg-canvas text-center font-display text-2xl font-bold text-ink tabular-nums"
		/>
	{:else}
		<button
			type="button"
			data-position
			on:click={() => startEditingPosition(option.id, index)}
			aria-label="Position {index + 1}: {option.label}. Change position"
			title="Change position"
			class="flex h-12 min-w-12 shrink-0 items-center justify-center rounded-xl border border-line-strong bg-canvas px-2 font-display text-2xl font-bold text-ink tabular-nums transition-colors hover:border-accent hover:text-accent"
		>
			{index + 1}
		</button>
	{/if}
{/snippet}

{#snippet stepButtons(option: AirbnbVoteOptionEnrichedDto, index: number)}
	<button
		type="button"
		on:click={(e) => handleMove(e, option.id, index - 1)}
		aria-disabled={index === 0}
		aria-label="Move {option.label} up"
		title="Move up"
		class={moveClass}
	>
		<Icon name="chevron-up" class="size-5" />
	</button>
	<button
		type="button"
		on:click={(e) => handleMove(e, option.id, index + 1)}
		aria-disabled={index === rankedOptions.length - 1}
		aria-label="Move {option.label} down"
		title="Move down"
		class={moveClass}
	>
		<Icon name="chevron-down" class="size-5" />
	</button>
{/snippet}

{#snippet dragHandle(option: AirbnbVoteOptionEnrichedDto, index: number)}
	<!-- Not a button element: Firefox does not start a drag on one -->
	<div
		on:touchstart={(e) => handleHandleTouchStart(e, option.id)}
		on:keydown={(e) => handleHandleKeydown(e, option.id, index)}
		class="btn btn-quiet btn-icon cursor-grab touch-none select-none active:cursor-grabbing"
		role="button"
		tabindex="0"
		aria-label="Drag {option.label} to reorder, or press the up and down arrow keys"
		title="Drag to reorder"
	>
		<Icon name="grip" class="size-5" />
	</div>
{/snippet}

<div class="page max-lg:pb-0 lg:max-w-[100rem]">
	{#if loading}
		<StateMessage kind="loading" title="Loading vote…" />
	{:else if error}
		<StateMessage kind="error" title="This vote could not be loaded" text={error}>
			<a href="/" class="btn btn-secondary">All votes</a>
			<button type="button" on:click={loadVote} class="btn btn-secondary">Try again</button>
		</StateMessage>
	{:else if vote}
		{@const ranking = vote.voteType === 'RANKING'}
		{@const hasOptions = vote.options.length > 0}
		<PageHeader title={vote.title} subtitle={vote.description ?? ''} back={{ href: '/', label: 'All votes' }}>
			{#snippet meta()}
				{#if vote?.done}<span class="badge badge-good"><Icon name="check" /> Completed</span>{/if}
				<span class="badge">{ranking ? 'Ranking' : 'Simple vote'}</span>
				{#if vote?.allowMultiVote}<span class="badge">Multiple choices allowed</span>{/if}
				{#if vacationDates}
					<span class="inline-flex items-center gap-1.5"><Icon name="calendar" /> {formatDateRange(vacationDates)}</span>
				{/if}
			{/snippet}
			{#snippet actions()}
				<button type="button" on:click={loadVote} class="btn btn-quiet max-sm:-ml-4"><Icon name="refresh" /> Reload</button>
			{/snippet}
		</PageHeader>

		<div
			class={hasOptions
				? 'lg:grid lg:grid-cols-[minmax(0,3fr)_minmax(0,2fr)] lg:items-start lg:gap-6 2xl:grid-cols-[minmax(0,56rem)_minmax(0,1fr)]'
				: 'max-w-3xl pb-16'}
		>
			<div class="min-w-0">
				{#if vote.communityVote || vote.canAddOptions}
					<div class="mb-8">
						{#if showAddEntry}
							<div class="card border-accent p-4 sm:p-5">
								<OptionForm
									title="Add your entry"
									submitLabel="Add entry"
									{vacationDates}
									submitting={addingEntry}
									error={addEntryError}
									onSubmit={handleAddEntry}
									onCancel={() => (showAddEntry = false)}
								/>
							</div>
						{:else if hasOptions && vote.canAddOptions}
							<button type="button" on:click={openAddEntry} class="btn btn-secondary max-sm:w-full">
								<Icon name="plus" /> Add your entry
							</button>
						{/if}
						{#if vote.communityVote}
							<p class="mt-3 text-sm text-muted">Everyone can add entries. You can only edit your own.</p>
						{/if}
					</div>
				{/if}

				{#if !hasOptions}
					{#if !showAddEntry}
						<StateMessage kind="empty" icon="image" title="No entries yet">
							{#if vote.canAddOptions}
								<button type="button" on:click={openAddEntry} class="btn btn-primary"><Icon name="plus" /> Add your entry</button>
							{/if}
						</StateMessage>
					{/if}
				{:else if ranking}
					<div class="mb-4 flex items-start justify-between gap-3">
						<div>
							<h2 class="section-title">Your ranking</h2>
							<p class="mt-1 text-sm text-muted">Favourite first. Drag, use the arrows or change the number.</p>
						</div>
						<button type="button" on:click={() => (compact = !compact)} aria-pressed={compact} class="btn btn-secondary shrink-0">
							{#if compact}<Icon name="check" />{/if} Compact view
						</button>
					</div>
					{#if newOptionIds.size > 0}
						<p class="note note-warn mb-4">
							{newOptionIds.size} new {newOptionIds.size === 1 ? 'option has' : 'options have'} been added since your last vote. Please rank {newOptionIds.size === 1 ? 'it' : 'them'} too.
						</p>
					{/if}

					<div bind:this={rankedList} class="relative [overflow-anchor:none] {compact ? 'space-y-2' : 'space-y-4'}">
						{#each rankedListings as option, index (option.id)}
							{@const isEditing = editingOptionId === option.id}
							<!-- svelte-ignore a11y_no_static_element_interactions -->
							<div
								animate:flip={{ duration: () => (draggedItem !== null || prefersReducedMotion.current ? 0 : 200) }}
								draggable={!isEditing && editingPositionForOption !== option.id}
								on:dragstart={(e) => handleDragStart(e, option.id)}
								on:dragover={handleDragOver}
								on:drop|preventDefault
								on:dragend={handleDragEnd}
								on:touchmove|nonpassive={handleTouchMove}
								on:touchend={handleTouchEnd}
								on:touchcancel={handleTouchEnd}
								data-option-id={option.id}
								class="scroll-mt-4 scroll-mb-28 rounded-2xl {draggedItem === option.id ? 'opacity-60 outline-2 outline-offset-2 outline-accent outline-dashed' : ''}"
							>
								{#if isEditing}
									{@render editForm(option)}
								{:else if compact}
									<div
										class="card flex items-center gap-2 p-2 {selectedOptionId === option.id ? 'border-accent ring-2 ring-accent' : newOptionIds.has(option.id) ? 'border-warn/60' : ''}"
									>
										{@render position(option, index)}
										<div class="size-12 shrink-0 overflow-hidden rounded-lg max-sm:hidden"><ListingPhoto {option} zoom={false} /></div>
										<div class="min-w-0 flex-1">
											<h3 class="line-clamp-2 text-sm font-semibold break-words sm:text-base">{option.label}</h3>
											{#if newOptionIds.has(option.id)}<span class="text-xs text-warn">New since your vote</span>{/if}
										</div>
										<div class="flex shrink-0">
											{@render stepButtons(option, index)}
											{@render dragHandle(option, index)}
										</div>
									</div>
								{:else}
									<ListingCard
										{option}
										{gallery}
										{originName}
										{vacationDates}
										isNew={newOptionIds.has(option.id)}
										selected={selectedOptionId === option.id}
										onShowOnMap={() => showOnMap(option.id)}
									>
										{#snippet overlay()}{@render position(option, index)}{/snippet}
										{#snippet actions()}{@render entryActions(option)}{/snippet}
										<div class="flex items-center gap-1">
											<button
												type="button"
												on:click={(e) => handleMove(e, option.id, 0)}
												aria-disabled={index === 0}
												aria-label="Move {option.label} to the top"
												title="Move to the top"
												class={moveClass}
											>
												<Icon name="to-top" class="size-5" />
											</button>
											{@render stepButtons(option, index)}
											<button
												type="button"
												on:click={(e) => handleMove(e, option.id, rankedOptions.length - 1)}
												aria-disabled={index === rankedOptions.length - 1}
												aria-label="Move {option.label} to the bottom"
												title="Move to the bottom"
												class={moveClass}
											>
												<Icon name="to-bottom" class="size-5" />
											</button>
											<div class="ml-auto">{@render dragHandle(option, index)}</div>
										</div>
									</ListingCard>
								{/if}
							</div>
						{/each}
					</div>
				{:else}
					<h2 class="section-title mb-4">{vote.allowMultiVote ? 'Choose one or more' : 'Choose one'}</h2>

					<div class="space-y-4">
						{#each vote.options as option (option.id)}
							{@const chosen = selections.has(option.id)}
							<div
								data-option-id={option.id}
								class="scroll-mt-4 scroll-mb-28 rounded-2xl {selectedOptionId === option.id ? 'outline-2 outline-offset-4 outline-accent' : ''}"
							>
								{#if editingOptionId === option.id}
									{@render editForm(option)}
								{:else}
									<ListingCard
										{option}
										{gallery}
										{originName}
										{vacationDates}
										selected={chosen}
										onShowOnMap={() => showOnMap(option.id)}
									>
										{#snippet actions()}{@render entryActions(option)}{/snippet}
										<button
											type="button"
											on:click={() => toggleSelection(option.id)}
											aria-pressed={chosen}
											class="btn btn-secondary w-full {chosen ? 'border-accent bg-accent/15 text-accent-strong' : ''}"
										>
											<span
												class="flex size-5 items-center justify-center border-2 {vote.allowMultiVote ? 'rounded' : 'rounded-full'} {chosen ? 'border-accent bg-accent text-accent-ink' : 'border-line-strong'}"
											>
												{#if chosen}<Icon name="check" />{/if}
											</span>
											{chosen ? 'Chosen' : 'Choose'} <span class="sr-only">{option.label}</span>
										</button>
									</ListingCard>
								{/if}
							</div>
						{/each}
					</div>
				{/if}

				{#if hasOptions}
					<!-- Invisible instead of removed below the map sheet, so the page keeps its scroll position -->
					<div
						bind:this={submitBar}
						class="sticky bottom-0 z-10 mt-4 border-t border-line bg-canvas py-3 max-lg:-mx-4 max-lg:px-4 max-lg:pb-[calc(0.75rem+env(safe-area-inset-bottom))] sm:max-lg:-mx-6 sm:max-lg:px-6 lg:-mx-1 lg:px-1"
						class:invisible={!desktop && mapOpen}
					>
						{#if submitError}<p role="alert" class="note note-bad mb-3">{submitError}</p>{/if}
						{#if submitSuccess}<p role="status" class="note mb-3">Vote submitted. Opening the results…</p>{/if}
						<!-- An open form has the primary button, so Save is not mistaken for this one -->
						<div class="flex gap-2">
							<button type="button" on:click={handleSubmit} disabled={submitting || submitSuccess} class="btn btn-lg flex-1 {showAddEntry || editingOptionId !== null ? 'btn-secondary' : 'btn-primary'}">
								{#if submitting}
									<span class="size-5 animate-spin rounded-full border-2 border-accent-ink/30 border-t-accent-ink"></span> Submitting…
								{:else if submitSuccess}
									<Icon name="check" class="size-5" /> Submitted
								{:else}
									Submit vote
								{/if}
							</button>
							{#if !desktop}
								<button type="button" on:click={() => (mapOpen = true)} class="btn btn-secondary btn-lg"><Icon name="map" class="size-5" /> Map</button>
							{/if}
						</div>
					</div>
				{/if}
			</div>

			{#if hasOptions}
				<!-- Beside the options on desktop; on mobile a bottom sheet opened from the bar -->
				<div
					class="max-lg:fixed max-lg:inset-x-0 max-lg:bottom-0 max-lg:z-[1100] max-lg:max-h-[80dvh] max-lg:overflow-y-auto max-lg:overscroll-contain max-lg:rounded-t-2xl max-lg:border-t max-lg:border-line-strong max-lg:bg-surface max-lg:pb-[env(safe-area-inset-bottom)] lg:sticky lg:top-4 lg:max-h-[calc(100vh-2rem)] lg:overflow-y-auto"
					class:max-lg:hidden={!mapOpen}
				>
					<VoteMap
						options={vote.options}
						{origin}
						selectedId={selectedOptionId}
						bind:open={mapOpen}
						onSelect={selectOption}
						onSetLocation={startSetLocation}
						badges={mapBadges}
						height={desktop ? 'calc(100vh - 12rem)' : '40dvh'}
						popups={desktop}
						closeLabel={desktop ? 'Hide' : 'Close'}
					>
						<svelte:fragment slot="selected">
							{#if !desktop && selectedOption}
								{@const url = listingUrl(selectedOption)}
								<div class="mt-3 flex gap-3 rounded-xl bg-raised p-3">
									<div class="size-20 shrink-0 overflow-hidden rounded-lg"><ListingPhoto option={selectedOption} zoom={false} /></div>
									<div class="min-w-0 flex-1">
										<p class="truncate font-semibold">
											{#if mapBadges[selectedOption.id]}<span class="mr-1 text-muted">{ranking ? '#' : ''}{mapBadges[selectedOption.id]}</span>{/if}{selectedOption.label}
										</p>
										<ListingFacts option={selectedOption} {originName} />
										<div class="flex flex-wrap gap-x-5 text-sm">
											<button type="button" on:click={() => selectedOption && showInList(selectedOption.id)} class="link min-h-11">Show in list</button>
											{#if url}
												<a href={url} target="_blank" rel="noopener noreferrer" class="link inline-flex min-h-11 items-center gap-1.5">
													View on {siteName(url)} <Icon name="external" />
												</a>
											{/if}
										</div>
									</div>
								</div>
							{/if}
						</svelte:fragment>
					</VoteMap>
				</div>
			{/if}
		</div>
	{/if}
</div>
