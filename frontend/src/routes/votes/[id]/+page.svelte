<script lang="ts">
	import { page } from '$app/stores';
	import { onMount, tick } from 'svelte';
	import { getEnrichedVoteApi, getVoteApi, getVoteCollaboratorApi, getUserApi, handleApiError } from '$lib/apiHelpers';
	import ListingCard from '$lib/listing/ListingCard.svelte';
	import { listingPictures, savedPicture } from '$lib/listing/listing';
	import Icon from '$lib/ui/Icon.svelte';
	import PageHeader from '$lib/ui/PageHeader.svelte';
	import StateMessage from '$lib/ui/StateMessage.svelte';
	import OptionForm from '$lib/OptionForm.svelte';
	import { dateToIso, formatDateRange, isoToDate, toStayDates, vacationDatesError } from '$lib/listingDates';
	import { siteOf } from '$lib/listingSite';
	import { saveCoverPicture } from '$lib/saveCoverPicture';
	import { optionToValues, toAddDto, toUpdateDto, type OptionFormValues } from '$lib/optionForm';
	import VoteMap from '$lib/map/VoteMap.svelte';
	import { DESKTOP_QUERY, routePoller, saveOptionLocation, travelOrigin } from '$lib/map/location';
	import { compareByDistance } from '$lib/map/travel';
	import type { TravelOriginDto, VoteWithEnrichedAirbnbOptionsDto, CollaboratorDto, UserDto } from '../../../generated/models';

	// Get vote ID from URL
	$: voteId = parseInt(String($page.params.id));

	// State
	let vote: VoteWithEnrichedAirbnbOptionsDto | null = null;
	let collaborators: CollaboratorDto[] = [];
	let allUsers: UserDto[] = [];
	$: vacationDates = toStayDates(dateToIso(vote?.vacationStart), dateToIso(vote?.vacationEnd));
	let loading = true;
	let error = '';

	// Edit description state
	let editingDescription = false;
	let descriptionDraft = '';
	let updatingDescription = false;
	let descriptionError = '';

	// Edit vacation dates state, as ISO days, empty when not set
	let editingVacationDates = false;
	let vacationStartDraft = '';
	let vacationEndDraft = '';
	let updatingVacationDates = false;
	let vacationDatesSaveError = '';

	// Collaborator management
	let showAddCollaborator = false;
	let selectedUserId = '';
	let addingCollaborator = false;
	let collaboratorError = '';

	// Share link
	let shareLink = '';
	let linkCopied = false;

	// Add option state
	let showAddOption = false;
	let addingOption = false;
	let optionError = '';

	// Edit option state
	let editingOptionId: number | null = null;
	let updatingOption = false;
	let editOptionError = '';

	// Refresh of scraped property details
	let rescrapingOptionId: number | null = null;

	// Map and distances
	let selectedOptionId: number | null = null;
	let mapOpen = false;
	let sortByDistance = false;
	let origin: TravelOriginDto | null = null;
	$: originName = origin?.name ?? 'the start';

	onMount(() => {
		mapOpen = window.matchMedia(DESKTOP_QUERY).matches;
		loadVoteData();
		shareLink = `${window.location.origin}/vote/${voteId}`;
		travelOrigin().then((o) => (origin = o)).catch(() => {});
	});

	$: displayedOptions = vote
		? sortByDistance
			? [...vote.options].sort(compareByDistance)
			: vote.options
		: [];
	$: gallery = listingPictures(displayedOptions);

	function selectOption(optionId: number) {
		selectedOptionId = optionId;
		document.getElementById(`option-${optionId}`)?.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
	}

	// From a travel chip: highlight the option on the map, opening the map if it is collapsed
	async function showOnMap(optionId: number) {
		selectedOptionId = optionId;
		mapOpen = true;
		await tick();
		document.getElementById('vote-map')?.scrollIntoView({ behavior: 'smooth', block: 'start' });
	}

	async function startSetLocation(optionId: number) {
		startEditOption(optionId);
		await tick();
		document.getElementById(`option-${optionId}`)?.scrollIntoView({ behavior: 'smooth' });
	}

	// Only swaps the options, a full reload would close open forms
	async function refreshOptions() {
		const updated = await getEnrichedVoteApi().getEnrichedAirbnbVote({ voteId });
		if (vote) vote.options = updated.options;
	}

	const refreshRoutesSoon = routePoller(async () => {
		await refreshOptions();
		return vote?.options;
	});

	async function loadVoteData() {
		loading = true;
		error = '';

		try {
			const enrichedVoteApi = getEnrichedVoteApi();
			const collaboratorApi = getVoteCollaboratorApi();
			const userApi = getUserApi();

			// Load vote, collaborators, and all users in parallel
			const [voteData, collaboratorsData, usersData] = await Promise.all([
				enrichedVoteApi.getEnrichedAirbnbVote({ voteId }),
				collaboratorApi.getCollaborators({ voteId }),
				userApi.getAllUsers()
			]);

			vote = voteData;
			collaborators = collaboratorsData;
			allUsers = usersData;

			// Allow all authenticated users to view and collaborate
			// (treating everyone as potential collaborators)
		} catch (err) {
			error = await handleApiError(err);
		} finally {
			loading = false;
		}
	}

	async function handleAddCollaborator() {
		if (!selectedUserId) {
			collaboratorError = 'Please select a user';
			return;
		}

		addingCollaborator = true;
		collaboratorError = '';

		try {
			const collaboratorApi = getVoteCollaboratorApi();
			const newCollaborator = await collaboratorApi.addCollaborator({
				voteId,
				addCollaboratorDto: { userId: selectedUserId }
			});

			collaborators = [...collaborators, newCollaborator];
			selectedUserId = '';
			showAddCollaborator = false;
		} catch (err) {
			collaboratorError = await handleApiError(err);
		} finally {
			addingCollaborator = false;
		}
	}

	async function handleRemoveCollaborator(collaboratorId: number) {
		if (!confirm('Are you sure you want to remove this collaborator?')) {
			return;
		}

		try {
			const collaboratorApi = getVoteCollaboratorApi();
			await collaboratorApi.removeCollaborator({ voteId, collaboratorId });
			collaborators = collaborators.filter(c => c.id !== collaboratorId);
		} catch (err) {
			alert(await handleApiError(err));
		}
	}

	async function handleAddOption(values: OptionFormValues) {
		addingOption = true;
		optionError = '';

		try {
			const created = await getVoteApi().addVoteOption({ voteId, airbnbVoteOptionDto: toAddDto(values) });
			if (created.optionId != null) await saveCoverPicture(voteId, created.optionId, values.picture);
			if (created.optionId != null && (await saveOptionLocation(voteId, created.optionId, null, values.location))) {
				refreshRoutesSoon();
			}

			// Reload vote data to get the new option
			await loadVoteData();
			showAddOption = false;
		} catch (err) {
			optionError = await handleApiError(err);
		} finally {
			addingOption = false;
		}
	}

	async function handleRescrapeOption(optionId: number) {
		rescrapingOptionId = optionId;

		try {
			await getVoteApi().rescrapeVoteOption({ voteId, optionId });
		} catch (err) {
			alert(await handleApiError(err));
		}

		try {
			await refreshOptions();
		} catch (err) {
			alert(await handleApiError(err));
		} finally {
			rescrapingOptionId = null;
		}
	}

	async function handleDeleteOption(optionId: number) {
		if (!confirm('Are you sure you want to delete this option?')) {
			return;
		}

		try {
			const voteApi = getVoteApi();
			await voteApi.deleteVoteOption({ voteId, optionId });
			await loadVoteData();
		} catch (err) {
			alert(await handleApiError(err));
		}
	}

	function startEditOption(optionId: number) {
		editingOptionId = optionId;
		editOptionError = '';
		showAddOption = false; // Close add form if open
	}

	function cancelEditOption() {
		editingOptionId = null;
		editOptionError = '';
	}

	async function handleUpdateOption(values: OptionFormValues) {
		if (editingOptionId === null) return;

		updatingOption = true;
		editOptionError = '';

		try {
			await getVoteApi().updateVoteOption({
				voteId,
				optionId: editingOptionId,
				updateVoteOptionDto: toUpdateDto(values)
			});
			await saveCoverPicture(voteId, editingOptionId, values.picture);
			const previous = vote?.options.find((o) => o.id === editingOptionId)?.location;
			if (await saveOptionLocation(voteId, editingOptionId, previous, values.location)) refreshRoutesSoon();

			// Reload vote data to get the updated option
			await loadVoteData();
			cancelEditOption();
		} catch (err) {
			editOptionError = await handleApiError(err);
			// The link may be saved although the location was not; the old one would keep its old dot
			await refreshOptions().catch(() => {});
		} finally {
			updatingOption = false;
		}
	}

	function startEditDescription() {
		descriptionDraft = vote?.description ?? '';
		descriptionError = '';
		editingDescription = true;
	}

	function cancelEditDescription() {
		editingDescription = false;
		descriptionError = '';
	}

	async function handleUpdateDescription() {
		if (!vote) return;

		updatingDescription = true;
		descriptionError = '';

		try {
			const description = descriptionDraft.trim() || undefined;
			await getVoteApi().updateAirbnbVote({
				voteId,
				createAirbnbVoteDto: {
					title: vote.title,
					description,
					voteType: vote.voteType,
					allowMultiVote: vote.allowMultiVote,
					allowAnonymousVote: vote.allowAnonymousVote,
					communityVote: vote.communityVote,
					done: vote.done,
					// Ignored on update, options have their own endpoints
					options: []
				}
			});
			vote.description = description;
			cancelEditDescription();
		} catch (err) {
			descriptionError = await handleApiError(err);
		} finally {
			updatingDescription = false;
		}
	}

	function startEditVacationDates() {
		vacationStartDraft = vacationDates?.checkIn ?? '';
		vacationEndDraft = vacationDates?.checkOut ?? '';
		vacationDatesSaveError = '';
		editingVacationDates = true;
	}

	function cancelEditVacationDates() {
		editingVacationDates = false;
		vacationDatesSaveError = '';
	}

	function clearVacationDatesDraft() {
		vacationStartDraft = '';
		vacationEndDraft = '';
	}

	async function handleUpdateVacationDates() {
		if (!vote) return;

		vacationDatesSaveError = vacationDatesError(vacationStartDraft, vacationEndDraft) ?? '';
		if (vacationDatesSaveError) return;

		updatingVacationDates = true;

		try {
			// Both missing clears the dates
			const vacationStart = isoToDate(vacationStartDraft) ?? undefined;
			const vacationEnd = isoToDate(vacationEndDraft) ?? undefined;
			await getVoteApi().updateVacationDates({ voteId, vacationDatesDto: { vacationStart, vacationEnd } });
			vote.vacationStart = vacationStart;
			vote.vacationEnd = vacationEnd;
			cancelEditVacationDates();
		} catch (err) {
			vacationDatesSaveError = await handleApiError(err);
		} finally {
			updatingVacationDates = false;
		}
	}

	async function handleToggleDone() {
		if (!vote) return;

		try {
			const voteApi = getVoteApi();
			await voteApi.markVoteAsDone({ voteId, done: !vote.done });
			vote.done = !vote.done;
			// The server decides about the availability dots, and a done vote has none
			await refreshOptions();
		} catch (err) {
			alert(await handleApiError(err));
		}
	}

	function copyShareLink() {
		navigator.clipboard.writeText(shareLink);
		linkCopied = true;
		setTimeout(() => {
			linkCopied = false;
		}, 2000);
	}

	// Filter out users who are already collaborators
	$: availableUsers = allUsers.filter(
		user => !collaborators.some(c => c.userId === user.id)
	);
</script>

<div class="page">
	{#if loading}
		<StateMessage kind="loading" title="Loading vote…" />
	{:else if error}
		<StateMessage kind="error" title="The vote could not be loaded" text={error}>
			<a href="/" class="btn btn-secondary">All votes</a>
		</StateMessage>
	{:else if vote}
		<PageHeader
			title={vote.title}
			subtitle={editingDescription ? '' : vote.description}
			back={{ href: '/', label: 'All votes' }}
		>
			{#snippet meta()}
				{#if vote?.done}
					<span class="badge"><Icon name="check" class="size-3.5" /> Finished</span>
				{:else}
					<span class="badge badge-good">Open</span>
				{/if}
				<span class="badge">{vote?.voteType === 'RANKING' ? 'Ranking' : 'Simple vote'}</span>
				{#if vote?.allowMultiVote}<span class="badge">Multiple votes allowed</span>{/if}
				{#if vote?.allowAnonymousVote}<span class="badge">Anonymous voting</span>{/if}
				{#if vacationDates}
					<span class="inline-flex items-center gap-1.5">
						<Icon name="calendar" />
						<span class="sr-only">Vacation dates:</span>
						{formatDateRange(vacationDates)}
					</span>
				{/if}
			{/snippet}
			{#snippet actions()}
				{#if vote?.isCreator}
					{#if vote.voteType === 'RANKING'}
						<a href="/votes/{voteId}/analysis" class="btn btn-secondary">Analysis</a>
					{/if}
					<a href="/votes/{voteId}/results" class="btn btn-secondary">Results</a>
				{/if}
				<a href="/vote/{voteId}" class="btn btn-primary max-sm:flex-1">Vote</a>
			{/snippet}
		</PageHeader>

		{#if vote.isCreator}
			<div class="-mt-3 mb-6 space-y-3 sm:-mt-5">
				{#if !editingDescription || !editingVacationDates}
					<div class="-ml-3 flex flex-wrap">
						{#if !editingDescription}
							<button type="button" on:click={startEditDescription} class="btn btn-quiet px-3">
								<Icon name={vote.description ? 'edit' : 'plus'} />
								{vote.description ? 'Edit description' : 'Add description'}
							</button>
						{/if}
						{#if !editingVacationDates}
							<button type="button" on:click={startEditVacationDates} class="btn btn-quiet px-3">
								<Icon name="calendar" />
								{vacationDates ? 'Edit vacation dates' : 'Add vacation dates'}
							</button>
						{/if}
					</div>
				{/if}

				{#if editingDescription}
					<div class="card max-w-2xl p-4 sm:p-5">
						{#if descriptionError}<p role="alert" class="note note-bad mb-3">{descriptionError}</p>{/if}
						<label for="description" class="field-label">Description (optional)</label>
						<textarea
							id="description"
							bind:value={descriptionDraft}
							placeholder="Add more details about this vote"
							disabled={updatingDescription}
							rows="3"
							class="field"
						></textarea>
						<div class="mt-3 flex gap-2">
							<button type="button" on:click={handleUpdateDescription} disabled={updatingDescription} class="btn btn-secondary">
								{updatingDescription ? 'Saving…' : 'Save description'}
							</button>
							<button type="button" on:click={cancelEditDescription} disabled={updatingDescription} class="btn btn-quiet">
								Cancel
							</button>
						</div>
					</div>
				{/if}

				{#if editingVacationDates}
					<div class="card max-w-2xl p-4 sm:p-5">
						{#if vacationDatesSaveError}<p role="alert" class="note note-bad mb-3">{vacationDatesSaveError}</p>{/if}
						<fieldset class="min-w-0">
							<legend class="mb-3 text-sm font-semibold">Vacation dates (optional)</legend>
							<div class="grid gap-4 sm:grid-cols-2">
								<label class="block min-w-0">
									<span class="field-label">From</span>
									<input type="date" bind:value={vacationStartDraft} disabled={updatingVacationDates} class="field" />
								</label>
								<label class="block min-w-0">
									<span class="field-label">To</span>
									<input type="date" bind:value={vacationEndDraft} disabled={updatingVacationDates} class="field" />
								</label>
							</div>
						</fieldset>
						<div class="mt-3 flex flex-wrap gap-2">
							<button type="button" on:click={handleUpdateVacationDates} disabled={updatingVacationDates} class="btn btn-secondary">
								{updatingVacationDates ? 'Saving…' : 'Save dates'}
							</button>
							<button type="button" on:click={cancelEditVacationDates} disabled={updatingVacationDates} class="btn btn-quiet">
								Cancel
							</button>
							{#if vacationStartDraft || vacationEndDraft}
								<button type="button" on:click={clearVacationDatesDraft} disabled={updatingVacationDates} class="btn btn-quiet sm:ml-auto">
									Clear dates
								</button>
							{/if}
						</div>
					</div>
				{/if}
			</div>
		{/if}

		<div class="grid gap-8 lg:grid-cols-[minmax(0,1fr)_20rem]">
			<div class="min-w-0 space-y-8">
				<section aria-labelledby="options-title">
					<div class="flex items-center gap-1">
						<h2 id="options-title" class="section-title mr-auto">
							Options <span class="font-normal text-muted tabular-nums">{vote.options.length}</span>
						</h2>
						<button type="button" on:click={loadVoteData} class="btn btn-quiet btn-icon" aria-label="Reload vote" title="Reload vote">
							<Icon name="refresh" />
						</button>
						{#if vote.canAddOptions && !showAddOption}
							<button
								type="button"
								on:click={() => {
									showAddOption = true;
									optionError = '';
								}}
								class="btn btn-secondary"
							>
								<Icon name="plus" /> Add option
							</button>
						{/if}
					</div>
					{#if vote.communityVote}
						<p class="mt-1 text-sm text-muted">Community vote: everyone can add entries and edit their own.</p>
					{/if}
					{#if vote.options.length > 1}
						<label class="mt-1 inline-flex min-h-11 items-center gap-2.5 text-sm text-muted">
							<input type="checkbox" bind:checked={sortByDistance} class="checkbox" />
							Sort by distance from {originName}
						</label>
					{/if}

					<div class="mt-3 space-y-4">
						{#if showAddOption}
							<div class="card p-4 sm:p-5">
								<OptionForm
									title="Add option"
									submitLabel="Add option"
									{vacationDates}
									submitting={addingOption}
									error={optionError}
									onSubmit={handleAddOption}
									onCancel={() => {
										showAddOption = false;
										optionError = '';
									}}
								/>
							</div>
						{/if}

						{#each displayedOptions as option (option.id)}
							<div id="option-{option.id}" class="scroll-mt-4">
								{#if editingOptionId === option.id}
									<div class="card border-accent p-4 sm:p-5">
										<OptionForm
											title="Edit option"
											submitLabel="Save option"
											initial={optionToValues(option)}
											savedLocation={option.location}
											savedAvailability={option.availability}
											savedPicture={savedPicture(option)}
											{vacationDates}
											submitting={updatingOption}
											error={editOptionError}
											onSubmit={handleUpdateOption}
											onCancel={cancelEditOption}
										/>
									</div>
								{:else}
									<ListingCard
										{option}
										{gallery}
										{originName}
										{vacationDates}
										selected={selectedOptionId === option.id}
										onShowOnMap={() => showOnMap(option.id)}
									>
										{#snippet actions()}
											{#if option.canEdit}
												<!-- Nothing can be fetched from Booking.com and unknown websites -->
												{#if siteOf(option.data?.airbnbLink)?.scraped}
													<button
														type="button"
														on:click={() => handleRescrapeOption(option.id)}
														disabled={rescrapingOptionId !== null}
														class="btn btn-quiet btn-icon"
														title="Fetch listing details again"
														aria-label="Fetch details of {option.label} again"
													>
														<Icon name="refresh" class="size-4 {rescrapingOptionId === option.id ? 'animate-spin' : ''}" />
													</button>
												{/if}
												<button
													type="button"
													on:click={() => startEditOption(option.id)}
													class="btn btn-quiet btn-icon"
													title="Edit option"
													aria-label="Edit {option.label}"
												>
													<Icon name="edit" />
												</button>
												<button
													type="button"
													on:click={() => handleDeleteOption(option.id)}
													class="btn btn-danger btn-icon"
													title="Delete option"
													aria-label="Delete {option.label}"
												>
													<Icon name="trash" />
												</button>
											{/if}
										{/snippet}
									</ListingCard>
								{/if}
							</div>
						{:else}
							{#if !showAddOption}
								<div class="card">
									<StateMessage
										kind="empty"
										icon="image"
										title="No options yet"
										text={vote.canAddOptions ? 'Add the first listing to vote on.' : ''}
									/>
								</div>
							{/if}
						{/each}
					</div>
				</section>

				<VoteMap
					options={vote.options}
					{origin}
					selectedId={selectedOptionId}
					bind:open={mapOpen}
					onSelect={selectOption}
					onSetLocation={startSetLocation}
				/>
			</div>

			<aside aria-label="Manage vote" class="card h-fit min-w-0 divide-y divide-line lg:sticky lg:top-6">
				<section class="p-4 sm:p-5">
					<h2 class="text-lg font-semibold">Share</h2>
					<label for="shareLink" class="field-label mt-1">Send this link so others can vote.</label>
					<div class="flex gap-2">
						<input id="shareLink" type="text" value={shareLink} readonly on:focus={(e) => e.currentTarget.select()} class="field" />
						<button type="button" on:click={copyShareLink} class="btn btn-secondary min-w-26 shrink-0">
							<Icon name={linkCopied ? 'check' : 'copy'} />
							<span aria-live="polite">{linkCopied ? 'Copied' : 'Copy'}</span>
						</button>
					</div>
				</section>

				{#if vote.isCreator}
					<section class="p-4 sm:p-5">
						<div class="flex items-center justify-between gap-2">
							<h2 class="text-lg font-semibold">Collaborators</h2>
							<button
								type="button"
								on:click={() => (showAddCollaborator = !showAddCollaborator)}
								aria-expanded={showAddCollaborator}
								class="btn btn-quiet -mr-3 px-3"
							>
								{#if showAddCollaborator}Cancel{:else}<Icon name="plus" /> Add{/if}
							</button>
						</div>

						{#if showAddCollaborator}
							<div class="inset mt-2 mb-3">
								{#if collaboratorError}<p role="alert" class="mb-3 text-sm text-bad">{collaboratorError}</p>{/if}
								<label for="collaborator" class="field-label">User</label>
								<select id="collaborator" bind:value={selectedUserId} class="field">
									<option value="">Select a user</option>
									{#each availableUsers as user}
										<option value={user.id}>{user.username} ({user.email})</option>
									{/each}
								</select>
								<button
									type="button"
									on:click={handleAddCollaborator}
									disabled={addingCollaborator || !selectedUserId}
									class="btn btn-secondary mt-3 w-full"
								>
									{addingCollaborator ? 'Adding…' : 'Add collaborator'}
								</button>
							</div>
						{/if}

						<ul class="space-y-1">
							{#each collaborators as collaborator}
								<li class="flex items-center justify-between gap-2">
									<div class="min-w-0 text-sm">
										<p class="truncate font-medium">{collaborator.username}</p>
										<p class="truncate text-muted">{collaborator.email}</p>
									</div>
									<button
										type="button"
										on:click={() => handleRemoveCollaborator(collaborator.id)}
										aria-label="Remove {collaborator.username}"
										class="btn btn-danger -mr-3 shrink-0 px-3"
									>
										Remove
									</button>
								</li>
							{:else}
								<li class="text-sm text-muted">No collaborators yet</li>
							{/each}
						</ul>
					</section>

					<section class="p-4 sm:p-5">
						<h2 class="mb-3 text-lg font-semibold">{vote.done ? 'This vote is finished' : 'This vote is open'}</h2>
						<button type="button" on:click={handleToggleDone} class="btn btn-secondary w-full">
							{vote.done ? 'Reopen vote' : 'Finish vote'}
						</button>
					</section>
				{/if}
			</aside>
		</div>
	{/if}
</div>
