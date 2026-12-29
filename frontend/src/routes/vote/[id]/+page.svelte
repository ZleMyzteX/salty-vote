<script lang="ts">
	import { goto } from '$app/navigation';
	import { page } from '$app/stores';
	import { onMount, tick } from 'svelte';
	import { getEnrichedVoteApi, getVoteApi, getVoteSubmissionApi, handleApiError, optionPictureUrl } from '$lib/apiHelpers';
	import AirbnbExternalData from '$lib/AirbnbExternalData.svelte';
	import ListingStatusDot from '$lib/ListingStatusDot.svelte';
	import DatesMismatchChip from '$lib/DatesMismatchChip.svelte';
	import OptionForm from '$lib/OptionForm.svelte';
	import { dateToIso, formatDateRange, toStayDates } from '$lib/listingDates';
	import { optionToValues, toAddDto, toUpdateDto, type OptionFormValues } from '$lib/optionForm';
	import VoteMap from '$lib/map/VoteMap.svelte';
	import TravelChip from '$lib/map/TravelChip.svelte';
	import { DESKTOP_QUERY, routePoller, saveOptionLocation, travelOrigin } from '$lib/map/location';
	import type { TravelOriginDto, VoteWithEnrichedAirbnbOptionsDto, VoteSubmissionDto, VoteSubmissionEntryDto } from '../../../generated/models';

	// Get vote ID from URL
	$: voteId = parseInt(String($page.params.id));

	// State
	let vote: VoteWithEnrichedAirbnbOptionsDto | null = null;
	$: vacationDates = toStayDates(dateToIso(vote?.vacationStart), dateToIso(vote?.vacationEnd));
	let loading = true;
	let error = '';
	let submitting = false;
	let submitSuccess = false;

	// Voting state
	let selections: Set<number> = new Set(); // optionId for simple votes

	// Drag and drop state for ranking
	let draggedItem: number | null = null;
	let rankedOptions: number[] = []; // Array of option IDs in ranked order
	let newOptionIds: Set<number> = new Set(); // Track newly added options that user hasn't ranked yet

	// Touch handling state for mobile
	let touchStartY: number = 0;
	let touchedItem: number | null = null;
	let isDraggingFromHandle: boolean = false;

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

		let entries: VoteSubmissionEntryDto[] = [];

		if (vote.voteType === 'RANKING') {
			// Validate that there are options to rank
			if (rankedOptions.length === 0) {
				alert('No options available to rank');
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
				alert('Please select at least one option');
				return;
			}
		}

		submitting = true;
		error = '';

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
			error = await handleApiError(err);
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
	}

	// Drag and drop handlers
	function handleDragStart(optionId: number) {
		draggedItem = optionId;
	}

	function handleDragOver(event: DragEvent, targetId: number) {
		event.preventDefault();

		if (draggedItem === null || draggedItem === targetId) return;

		const draggedIndex = rankedOptions.indexOf(draggedItem);
		const targetIndex = rankedOptions.indexOf(targetId);

		if (draggedIndex !== -1 && targetIndex !== -1) {
			const newRankedOptions = [...rankedOptions];
			newRankedOptions.splice(draggedIndex, 1);
			newRankedOptions.splice(targetIndex, 0, draggedItem);
			rankedOptions = newRankedOptions;
		}
	}

	function handleDragEnd() {
		draggedItem = null;
	}

	function moveUp(optionId: number) {
		const index = rankedOptions.indexOf(optionId);
		if (index > 0) {
			const newRankedOptions = [...rankedOptions];
			[newRankedOptions[index - 1], newRankedOptions[index]] =
				[newRankedOptions[index], newRankedOptions[index - 1]];
			rankedOptions = newRankedOptions;
		}
	}

	function moveDown(optionId: number) {
		const index = rankedOptions.indexOf(optionId);
		if (index < rankedOptions.length - 1) {
			const newRankedOptions = [...rankedOptions];
			[newRankedOptions[index], newRankedOptions[index + 1]] =
				[newRankedOptions[index + 1], newRankedOptions[index]];
			rankedOptions = newRankedOptions;
		}
	}

	function moveToTop(optionId: number) {
		const index = rankedOptions.indexOf(optionId);
		if (index > 0) {
			const newRankedOptions = [...rankedOptions];
			newRankedOptions.splice(index, 1);
			newRankedOptions.unshift(optionId);
			rankedOptions = newRankedOptions;
		}
	}

	function moveToBottom(optionId: number) {
		const index = rankedOptions.indexOf(optionId);
		if (index < rankedOptions.length - 1) {
			const newRankedOptions = [...rankedOptions];
			newRankedOptions.splice(index, 1);
			newRankedOptions.push(optionId);
			rankedOptions = newRankedOptions;
		}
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
			applyPositionChange(optionId);
		} else if (event.key === 'Escape') {
			editingPositionForOption = null;
			positionInputValue = '';
		}
	}

	function applyPositionChange(optionId: number) {
		const targetPosition = parseInt(positionInputValue);

		if (isNaN(targetPosition) || targetPosition < 1 || targetPosition > rankedOptions.length) {
			// Invalid position, cancel editing
			editingPositionForOption = null;
			positionInputValue = '';
			return;
		}

		const currentIndex = rankedOptions.indexOf(optionId);
		const targetIndex = targetPosition - 1;

		if (currentIndex !== -1 && currentIndex !== targetIndex) {
			const newRankedOptions = [...rankedOptions];
			// Remove from current position
			newRankedOptions.splice(currentIndex, 1);
			// Insert at target position
			newRankedOptions.splice(targetIndex, 0, optionId);
			rankedOptions = newRankedOptions;
		}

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

	function handleBack() {
		goto('/');
	}

	// Touch handlers for mobile - only allow dragging from handle
	function handleTouchStart(event: TouchEvent, optionId: number) {
		// Don't start dragging from main container touch
		isDraggingFromHandle = false;
	}

	function handleHandleTouchStart(event: TouchEvent, optionId: number) {
		event.stopPropagation();
		touchStartY = event.touches[0].clientY;
		touchedItem = optionId;
		draggedItem = optionId; // Show visual feedback
		isDraggingFromHandle = true;
	}

	function handleTouchMove(event: TouchEvent) {
		if (touchedItem === null || !isDraggingFromHandle) return;

		event.preventDefault(); // Prevent scrolling while dragging

		const touch = event.touches[0];

		// Determine which item we're hovering over
		const elements = document.elementsFromPoint(touch.clientX, touch.clientY);
		const targetElement = elements.find(el => el.hasAttribute('data-option-id'));

		if (targetElement) {
			const targetId = parseInt(targetElement.getAttribute('data-option-id') || '0');
			if (targetId && targetId !== touchedItem) {
				const touchedIndex = rankedOptions.indexOf(touchedItem);
				const targetIndex = rankedOptions.indexOf(targetId);

				if (touchedIndex !== -1 && targetIndex !== -1) {
					const newRankedOptions = [...rankedOptions];
					newRankedOptions.splice(touchedIndex, 1);
					newRankedOptions.splice(targetIndex, 0, touchedItem);
					rankedOptions = newRankedOptions;
					touchStartY = touch.clientY; // Update start position
				}
			}
		}
	}

	function handleTouchEnd() {
		touchedItem = null;
		draggedItem = null;
		touchStartY = 0;
		isDraggingFromHandle = false;
	}
</script>

<div class="min-h-screen overflow-x-clip bg-gradient-to-br from-gray-900 via-gray-800 to-gray-900 py-4 max-lg:pb-24 sm:py-8 sm:max-lg:pb-24">
	<div class="mx-auto max-w-4xl px-3 sm:px-4 lg:max-w-none lg:px-6">
		{#if loading}
			<div class="flex items-center justify-center py-20">
				<div class="text-center">
					<svg
						class="mx-auto h-12 w-12 animate-spin text-blue-500"
						xmlns="http://www.w3.org/2000/svg"
						fill="none"
						viewBox="0 0 24 24"
					>
						<circle class="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" stroke-width="4"></circle>
						<path class="opacity-75" fill="currentColor" d="M4 12a8 8 0 018-8V0C5.373 0 0 5.373 0 12h4zm2 5.291A7.962 7.962 0 014 12H0c0 3.042 1.135 5.824 3 7.938l3-2.647z"></path>
					</svg>
					<p class="mt-4 text-gray-300">Loading vote...</p>
				</div>
			</div>
		{:else if error}
			<div class="rounded-2xl border-2 border-red-800 bg-red-900/30 p-8 text-center backdrop-blur-sm">
				<div class="mb-3 text-4xl">⚠️</div>
				<p class="mb-4 text-lg font-semibold text-red-400">{error}</p>
				<button
					on:click={handleBack}
					class="rounded-xl bg-gray-700 px-6 py-2 font-semibold text-white transition-all hover:bg-gray-600"
				>
					Go Back
				</button>
			</div>
		{:else if vote}
			<div class="mb-6 sm:mb-8">
				<div class="mb-3 sm:mb-4 flex flex-col gap-2 sm:flex-row sm:items-center sm:gap-2">
					<button
						on:click={handleBack}
						class="text-gray-300 transition-colors hover:text-white text-sm sm:text-base"
					>
						← Back
					</button>
					<button
						on:click={loadVote}
						disabled={loading}
						class="rounded-xl border-2 border-blue-600 bg-blue-600/20 px-3 py-1.5 text-xs sm:text-sm font-semibold text-blue-300 backdrop-blur-sm transition-all duration-300 hover:bg-blue-600/30 disabled:opacity-50 self-start"
						title="Reload vote data"
					>
						{loading ? '↻ Reloading...' : '↻ Reload'}
					</button>
				</div>

				<div class="flex flex-wrap items-center gap-2 sm:gap-3">
					<h1 class="bg-gradient-to-r from-blue-400 to-purple-500 bg-clip-text text-2xl sm:text-3xl font-extrabold text-transparent">{vote.title}</h1>
					{#if vote.done}
						<span class="flex items-center gap-1 rounded-full bg-green-900/40 px-2.5 sm:px-3 py-1 text-xs sm:text-sm font-bold text-green-400 shadow-lg">
							<svg class="h-3 w-3 sm:h-4 sm:w-4" fill="currentColor" viewBox="0 0 20 20">
								<path fill-rule="evenodd" d="M10 18a8 8 0 100-16 8 8 0 000 16zm3.707-9.293a1 1 0 00-1.414-1.414L9 10.586 7.707 9.293a1 1 0 00-1.414 1.414l2 2a1 1 0 001.414 0l4-4z" clip-rule="evenodd" />
							</svg>
							Completed
						</span>
					{/if}
				</div>

				{#if vote.description}
					<p class="mt-2 text-sm sm:text-base text-gray-300">{vote.description}</p>
				{/if}
				{#if vacationDates}
					<p class="mt-2 text-sm sm:text-base text-gray-300">🗓️ Vacation dates: {formatDateRange(vacationDates)}</p>
				{/if}

				<div class="mt-3 sm:mt-4 flex flex-wrap gap-2 text-xs sm:text-sm">
					<span class="rounded-lg bg-gray-700/50 px-2.5 sm:px-3 py-1.5 font-medium text-gray-300">
						{vote.voteType === 'RANKING' ? '📊 Ranking Vote' : '✅ Simple Vote'}
					</span>
					{#if vote.allowMultiVote}
						<span class="rounded-lg bg-gray-700/50 px-2.5 sm:px-3 py-1.5 font-medium text-gray-300">Multiple selections allowed</span>
					{/if}
				</div>
			</div>

			{#if submitSuccess}
				<div class="mb-6 rounded-xl border-2 border-green-800 bg-green-900/30 p-4 sm:p-6 text-center backdrop-blur-sm">
					<div class="mb-2 text-3xl sm:text-4xl">✅</div>
					<p class="font-semibold text-green-400 text-sm sm:text-base">Vote submitted successfully! Redirecting to results...</p>
				</div>
			{/if}

			{#if error && !loading}
				<div class="mb-6 rounded-xl border-2 border-red-800 bg-red-900/30 p-4 sm:p-6 text-center backdrop-blur-sm">
					<div class="mb-2 text-3xl sm:text-4xl">⚠️</div>
					<p class="font-semibold text-red-400 text-sm sm:text-base">{error}</p>
				</div>
			{/if}


			<div class="lg:grid lg:grid-cols-[minmax(0,3fr)_minmax(0,2fr)] lg:items-start lg:gap-6 xl:grid-cols-2 2xl:grid-cols-[minmax(0,56rem)_minmax(0,1fr)]">
			<div class="rounded-2xl border-2 border-gray-700 bg-gradient-to-br from-gray-800/80 to-gray-900/80 p-4 sm:p-6 md:p-8 shadow-2xl backdrop-blur-sm">
				{#if vote.communityVote || vote.canAddOptions}
					<div class="mb-4 sm:mb-6">
						{#if vote.communityVote}
							<div class="mb-3 rounded-lg border-2 border-emerald-700 bg-emerald-900/20 p-3">
								<p class="text-xs sm:text-sm text-emerald-300">
									🤝 Everyone can add entries. You can only edit your own (highlighted).
								</p>
							</div>
						{/if}
						{#if showAddEntry}
							<div class="rounded-xl border-2 border-emerald-600 bg-gray-700/30 p-3 sm:p-4 backdrop-blur-sm">
								<OptionForm
									title="Add your entry"
									submitLabel="Add Entry"
									{vacationDates}
									submitting={addingEntry}
									error={addEntryError}
									onSubmit={handleAddEntry}
									onCancel={() => (showAddEntry = false)}
								/>
							</div>
						{:else if vote.canAddOptions}
							<button
								on:click={() => { showAddEntry = true; addEntryError = ''; editingOptionId = null; }}
								class="w-full rounded-xl border-2 border-dashed border-emerald-600 bg-emerald-600/10 px-4 py-3 text-sm sm:text-base font-bold text-emerald-300 transition-all hover:bg-emerald-600/20"
							>
								+ Add your entry
							</button>
						{/if}
					</div>
				{/if}

				{#if vote.voteType === 'RANKING'}
					<div class="mb-4 sm:mb-6">
						<h2 class="mb-2 text-lg sm:text-xl font-bold text-white">Rank Your Preferences</h2>
						<p class="text-xs sm:text-sm text-gray-300">
							Touch and drag to reorder on mobile, or use the arrow buttons. Top option is your #1 choice.
						</p>
						{#if newOptionIds.size > 0}
							<div class="mt-3 rounded-lg border-2 border-yellow-600 bg-yellow-900/20 p-3">
								<p class="text-sm text-yellow-300">
									⚠️ <strong>{newOptionIds.size}</strong> new {newOptionIds.size === 1 ? 'option has' : 'options have'} been added since your last submission. They are highlighted below - please rank them!
								</p>
							</div>
						{/if}
					</div>

					<div class="space-y-3">
						{#each rankedOptions as optionId, index (optionId)}
							{@const option = vote.options.find(o => o.id === optionId)}
							{@const isNewOption = newOptionIds.has(optionId)}
							{#if option}
								{@const isEditing = editingOptionId === optionId}
								<div
									draggable={!isEditing}
									on:dragstart={() => handleDragStart(optionId)}
									on:dragover={(e) => handleDragOver(e, optionId)}
									on:dragend={handleDragEnd}
									on:touchstart={(e) => handleTouchStart(e, optionId)}
									on:touchmove={handleTouchMove}
									on:touchend={handleTouchEnd}
									data-option-id={optionId}
									class:ring-4={selectedOptionId === optionId}
									class:ring-green-500={selectedOptionId === optionId}
									class="flex min-w-0 items-start gap-2 sm:gap-4 rounded-xl border-2 p-3 sm:p-4 backdrop-blur-sm transition-all hover:shadow-lg {option.isMine ? 'border-emerald-500 bg-gradient-to-br from-emerald-900/40 to-gray-800/40 hover:border-emerald-400 shadow-emerald-500/20' : isNewOption ? 'border-yellow-500 bg-gradient-to-br from-yellow-900/40 to-yellow-800/30 hover:border-yellow-400 shadow-yellow-500/20' : 'border-gray-600 bg-gradient-to-br from-gray-700/50 to-gray-800/50 hover:border-blue-500'}"
									class:opacity-50={draggedItem === optionId && !isDraggingFromHandle}
									class:scale-105={touchedItem === optionId && isDraggingFromHandle}
									class:shadow-blue-500={touchedItem === optionId && isDraggingFromHandle && !isNewOption}
									class:shadow-yellow-500={touchedItem === optionId && isDraggingFromHandle && isNewOption}
								>
									<div class="flex flex-col gap-1">
										<button
											on:click={() => moveToTop(optionId)}
											disabled={index === 0}
											class="rounded-lg bg-blue-700 px-2 sm:px-2.5 py-1 text-xs font-semibold text-white transition-all hover:bg-blue-600 disabled:opacity-30 min-w-[28px] sm:min-w-[32px]"
											title="Move to top"
										>
											⤒
										</button>
										<button
											on:click={() => moveUp(optionId)}
											disabled={index === 0}
											class="rounded-lg bg-gray-600 px-2 sm:px-2.5 py-1.5 sm:py-2 text-xs font-semibold text-white transition-all hover:bg-gray-500 disabled:opacity-30 min-w-[28px] sm:min-w-[32px]"
										>
											▲
										</button>
										<button
											on:click={() => moveDown(optionId)}
											disabled={index === rankedOptions.length - 1}
											class="rounded-lg bg-gray-600 px-2 sm:px-2.5 py-1.5 sm:py-2 text-xs font-semibold text-white transition-all hover:bg-gray-500 disabled:opacity-30 min-w-[28px] sm:min-w-[32px]"
										>
											▼
										</button>
										<button
											on:click={() => moveToBottom(optionId)}
											disabled={index === rankedOptions.length - 1}
											class="rounded-lg bg-blue-700 px-2 sm:px-2.5 py-1 text-xs font-semibold text-white transition-all hover:bg-blue-600 disabled:opacity-30 min-w-[28px] sm:min-w-[32px]"
											title="Move to bottom"
										>
											⤓
										</button>
									</div>

									{#if editingPositionForOption === optionId}
										<input
											type="text"
											inputmode="numeric"
											pattern="[0-9]*"
											min="1"
											max={rankedOptions.length}
											value={positionInputValue}
											on:input={handlePositionInput}
											on:keydown={(e) => handlePositionKeydown(e, optionId)}
											on:blur={() => handlePositionBlur(optionId)}
											class="flex h-10 w-10 sm:h-12 sm:w-12 flex-shrink-0 items-center justify-center rounded-full bg-gradient-to-br from-blue-400 to-purple-500 text-base sm:text-lg font-bold text-white shadow-lg text-center border-2 border-purple-400"
											autofocus
										/>
									{:else}
										<button
											on:click={() => startEditingPosition(optionId, index)}
											class="flex h-10 w-10 sm:h-12 sm:w-12 flex-shrink-0 items-center justify-center rounded-full bg-gradient-to-br from-blue-500 to-blue-600 text-base sm:text-lg font-bold text-white shadow-lg hover:from-blue-400 hover:to-blue-500 transition-all hover:scale-110 cursor-pointer"
											title="Click to enter position"
										>
											#{index + 1}
										</button>
									{/if}

									<div class="flex-1 min-w-0">
										{#if isEditing}
											<OptionForm
												title="Edit your entry"
												submitLabel="Save"
												initial={optionToValues(option)}
												savedLocation={option.location}
												{vacationDates}
												submitting={updatingEntry}
												error={editEntryError}
												onSubmit={handleUpdateEntry}
												onCancel={cancelEditEntry}
											/>
										{:else}
										<div class="flex items-start gap-2 flex-wrap mb-1">
											<h3 class="text-base sm:text-lg font-semibold text-white break-words">{option.label}</h3>
											<ListingStatusDot availability={option.availability} link={option.data?.airbnbLink} />
											{#if option.isMine}
												<span class="inline-flex items-center gap-1 rounded-full bg-emerald-600 px-2 py-0.5 text-xs font-bold text-white shadow-md">
													Your entry
												</span>
											{:else if isNewOption}
												<span class="inline-flex items-center gap-1 rounded-full bg-yellow-600 px-2 py-0.5 text-xs font-bold text-white shadow-md animate-pulse">
													✨ NEW
												</span>
											{/if}
											{#if option.canEdit}
												<span class="ml-auto flex gap-1">
													<button
														on:click={() => startEditEntry(optionId)}
														class="rounded-lg bg-blue-600 px-2 py-1 text-xs font-semibold text-white transition-all hover:bg-blue-700"
														title="Edit entry"
													>
														✏️
													</button>
													<button
														on:click={() => handleDeleteEntry(optionId)}
														class="rounded-lg bg-red-600 px-2 py-1 text-xs font-semibold text-white transition-all hover:bg-red-700"
														title="Delete entry"
													>
														🗑️
													</button>
												</span>
											{/if}
										</div>
										<DatesMismatchChip link={option.data?.airbnbLink} {vacationDates} />
										{#if option.createdByUsername}
											<p class="mb-1 text-xs text-gray-400">added by {option.createdByUsername}</p>
										{/if}
										{#if option.data}
											<div class="mt-1 space-y-1 text-xs sm:text-sm text-gray-300">
												{#if option.data.description}
													<p class="break-words">{option.data.description}</p>
												{/if}
												{#if option.data.benefits}
													<p class="text-green-400 break-words">✓ {option.data.benefits}</p>
												{/if}
												{#if option.data.disadvantages}
													<p class="text-red-400 break-words">✗ {option.data.disadvantages}</p>
												{/if}
												<div class="flex flex-wrap gap-2 sm:gap-3">
													{#if option.data.country}
														<span class="sm:whitespace-nowrap">📍 {option.data.country}</span>
													{/if}
													{#if option.data.travelTime > 0}
														<span class="sm:whitespace-nowrap">⏱️ {option.data.travelTime} hours</span>
													{/if}
													<TravelChip
														location={option.location}
														{originName}
														flightNeeded={option.data.flightNeeded}
														onSelect={() => showOnMap(option.id)}
													/>
													{#if option.data.airbnbPrice > 0}
														<span class="sm:whitespace-nowrap">💰 €{option.data.airbnbPrice.toFixed(2)} (Airbnb)</span>
													{/if}
													{#if option.data.totalPrice > 0}
														<span class="sm:whitespace-nowrap">💵 €{option.data.totalPrice.toFixed(2)} (Total/Person)</span>
													{/if}
													{#if option.data.flightNeeded}
														<span class="sm:whitespace-nowrap">✈️ Flight</span>
													{:else}
														<span class="sm:whitespace-nowrap">🚗 Car</span>
													{/if}
												</div>
												{#if option.data.airbnbLink && !option.externalData}
													<a
														href={option.data.airbnbLink}
														target="_blank"
														rel="noopener noreferrer"
														class="inline-block text-blue-400 hover:text-blue-300 break-all"
													>
														View on Airbnb →
													</a>
												{/if}
											</div>
										{/if}
										<!-- External Airbnb Data -->
										<AirbnbExternalData externalData={option.externalData} optionId={option.id} />
										{/if}
									</div>

									<div
										on:touchstart={(e) => handleHandleTouchStart(e, optionId)}
										class="cursor-grab active:cursor-grabbing text-xl sm:text-2xl text-gray-400 px-2 py-4 -mr-2 select-none touch-manipulation"
										role="button"
										tabindex="0"
										aria-label="Drag to reorder"
									>
										⋮⋮
									</div>
								</div>
							{/if}
						{/each}
					</div>
				{:else}
					<!-- Simple Vote -->
					<div class="mb-4 sm:mb-6">
						<h2 class="mb-2 text-lg sm:text-xl font-bold text-white">Select Your Choice{vote.allowMultiVote ? '(s)' : ''}</h2>
						<p class="text-xs sm:text-sm text-gray-300">
							{vote.allowMultiVote ? 'Select one or more options' : 'Select one option'}
						</p>
					</div>

					<div class="space-y-3">
						{#each vote.options as option (option.id)}
							<button
								type="button"
								on:click={() => toggleSelection(option.id)}
								data-option-id={option.id}
								class:ring-4={selectedOptionId === option.id}
								class:ring-green-500={selectedOptionId === option.id}
								class="w-full rounded-xl border-2 p-3 sm:p-4 text-left transition-all {selections.has(option.id) ? 'border-blue-500 bg-gradient-to-br from-blue-900/40 to-blue-800/30 shadow-lg shadow-blue-500/20' : 'border-gray-600 bg-gradient-to-br from-gray-700/50 to-gray-800/50 hover:border-blue-400 hover:shadow-lg'}"
							>
								<div class="flex items-start gap-3">
									<div
										class="flex h-6 w-6 flex-shrink-0 items-center justify-center rounded-full border-2 transition-all {selections.has(option.id) ? 'border-blue-500 bg-gradient-to-br from-blue-500 to-blue-600 shadow-lg' : 'border-gray-400'}"
									>
										{#if selections.has(option.id)}
											<svg class="h-4 w-4 text-white" fill="none" stroke="currentColor" viewBox="0 0 24 24">
												<path stroke-linecap="round" stroke-linejoin="round" stroke-width="3" d="M5 13l4 4L19 7"></path>
											</svg>
										{/if}
									</div>

									<div class="flex-1 min-w-0">
										<div class="flex items-start gap-2 flex-wrap">
											<h3 class="text-base sm:text-lg font-semibold text-white break-words">{option.label}</h3>
											<ListingStatusDot availability={option.availability} link={option.data?.airbnbLink} />
											{#if option.isMine}
												<span class="rounded-full bg-emerald-600 px-2 py-0.5 text-xs font-bold text-white">Your entry</span>
											{/if}
										</div>
										<DatesMismatchChip link={option.data?.airbnbLink} {vacationDates} />
										{#if option.createdByUsername}
											<p class="text-xs text-gray-400">added by {option.createdByUsername}</p>
										{/if}
										{#if option.data}
											<div class="mt-1 space-y-1 text-xs sm:text-sm text-gray-300">
												{#if option.data.description}
													<p class="break-words">{option.data.description}</p>
												{/if}
												{#if option.data.benefits}
													<p class="text-green-400 break-words">✓ {option.data.benefits}</p>
												{/if}
												{#if option.data.disadvantages}
													<p class="text-red-400 break-words">✗ {option.data.disadvantages}</p>
												{/if}
												<div class="flex flex-wrap gap-2 sm:gap-3">
													{#if option.data.country}
														<span class="sm:whitespace-nowrap">📍 {option.data.country}</span>
													{/if}
													{#if option.data.travelTime > 0}
														<span class="sm:whitespace-nowrap">⏱️ {option.data.travelTime} hours</span>
													{/if}
													<TravelChip location={option.location} {originName} flightNeeded={option.data.flightNeeded} />
													{#if option.data.airbnbPrice > 0}
														<span class="sm:whitespace-nowrap">💰 €{option.data.airbnbPrice.toFixed(2)} (Airbnb)</span>
													{/if}
													{#if option.data.totalPrice > 0}
														<span class="sm:whitespace-nowrap">💵 €{option.data.totalPrice.toFixed(2)} (Total/Person)</span>
													{/if}
													{#if option.data.flightNeeded}
														<span class="sm:whitespace-nowrap">✈️ Flight</span>
													{:else}
														<span class="sm:whitespace-nowrap">🚗 Car</span>
													{/if}
												</div>
												{#if option.data.airbnbLink && !option.externalData}
													<a
														href={option.data.airbnbLink}
														target="_blank"
														rel="noopener noreferrer"
														class="inline-block text-blue-400 hover:text-blue-300 break-all"
														on:click|stopPropagation
													>
														View on Airbnb →
													</a>
												{/if}
											</div>
										{/if}
										<!-- External Airbnb Data -->
										<AirbnbExternalData externalData={option.externalData} optionId={option.id} />
									</div>
								</div>
							</button>
						{/each}
					</div>
				{/if}

				<button
					on:click={handleSubmit}
					disabled={submitting || submitSuccess}
					class="mt-6 sm:mt-8 w-full rounded-xl bg-gradient-to-r from-blue-600 to-blue-700 px-4 py-3 sm:py-4 text-base sm:text-lg font-bold text-white shadow-lg transition-all duration-300 hover:scale-105 hover:shadow-blue-500/50 disabled:cursor-not-allowed disabled:opacity-50 disabled:hover:scale-100"
				>
					{#if submitting}
						<span class="inline-flex items-center">
							<svg
								class="-ml-1 mr-3 h-5 w-5 animate-spin text-white"
								xmlns="http://www.w3.org/2000/svg"
								fill="none"
								viewBox="0 0 24 24"
							>
								<circle class="opacity-25" cx="12" cy="12" r="10" stroke="currentColor" stroke-width="4"></circle>
								<path class="opacity-75" fill="currentColor" d="M4 12a8 8 0 018-8V0C5.373 0 0 5.373 0 12h4zm2 5.291A7.962 7.962 0 014 12H0c0 3.042 1.135 5.824 3 7.938l3-2.647z"></path>
							</svg>
							Submitting...
						</span>
					{:else if submitSuccess}
						✅ Submitted
					{:else}
						Submit Vote
					{/if}
				</button>
			</div>

			<!-- Beside the options on desktop; on mobile a bottom sheet opened by the floating button -->
			<div
				class="max-lg:fixed max-lg:inset-x-0 max-lg:bottom-0 max-lg:z-[1100] max-lg:max-h-[80dvh] max-lg:overflow-y-auto max-lg:overscroll-contain max-lg:rounded-t-2xl max-lg:bg-gray-900 max-lg:pb-[env(safe-area-inset-bottom)] max-lg:shadow-[0_-8px_30px_rgba(0,0,0,0.6)] lg:sticky lg:top-4 lg:max-h-[calc(100vh-2rem)] lg:overflow-y-auto"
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
					closeLabel={desktop ? 'Hide' : '✕ Close'}
				>
					<svelte:fragment slot="selected">
						{#if !desktop && selectedOption}
							<div class="mt-3 flex gap-3 rounded-xl border-2 border-green-500 bg-gray-800 p-3">
								{#if selectedOption.externalData?.hasPictureDownloaded}
									<img src={optionPictureUrl(selectedOption.id)} alt="" class="h-16 w-16 flex-shrink-0 rounded-lg object-cover" />
								{/if}
								<div class="min-w-0 flex-1 text-xs text-gray-300">
									<p class="truncate text-sm font-semibold text-white">
										{#if mapBadges[selectedOption.id]}<span class="mr-1">{vote.voteType === 'RANKING' ? '#' : ''}{mapBadges[selectedOption.id]}</span>{/if}{selectedOption.label}
									</p>
									<TravelChip location={selectedOption.location} {originName} flightNeeded={selectedOption.data?.flightNeeded} />
									{#if selectedOption.data && selectedOption.data.totalPrice > 0}
										<p>💵 €{selectedOption.data.totalPrice.toFixed(2)} (Total/Person)</p>
									{/if}
									<div class="mt-1 flex flex-wrap gap-4 font-semibold text-blue-400">
										<button type="button" on:click={() => showInList(selectedOption.id)} class="py-1">Show in list</button>
										{#if selectedOption.externalData?.sourceUrl || selectedOption.data?.airbnbLink}
											<a href={selectedOption.externalData?.sourceUrl || selectedOption.data?.airbnbLink} target="_blank" rel="noopener noreferrer" class="py-1">View listing →</a>
										{/if}
									</div>
								</div>
							</div>
						{/if}
					</svelte:fragment>
				</VoteMap>
			</div>
			</div>

			{#if !desktop && !mapOpen}
				<button
					type="button"
					on:click={() => (mapOpen = true)}
					class="fixed right-4 bottom-[calc(1rem+env(safe-area-inset-bottom))] z-[1100] rounded-full border-2 border-blue-400 bg-blue-600 px-5 py-3 text-sm font-bold text-white shadow-2xl"
				>
					🗺️ Map
				</button>
			{/if}
		{/if}
	</div>
</div>
