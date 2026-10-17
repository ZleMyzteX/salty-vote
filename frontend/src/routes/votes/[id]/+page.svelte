<script lang="ts">
	import { goto } from '$app/navigation';
	import { page } from '$app/stores';
	import { onMount } from 'svelte';
	import { getEnrichedVoteApi, getVoteApi, getVoteCollaboratorApi, getUserApi, handleApiError } from '$lib/apiHelpers';
	import AirbnbExternalData from '$lib/AirbnbExternalData.svelte';
	import type { VoteWithEnrichedAirbnbOptionsDto, CollaboratorDto, UserDto, AirbnbVoteOptionDto, UpdateVoteOptionDto } from '../../../generated/models';

	// Get vote ID from URL
	$: voteId = parseInt(String($page.params.id));

	// State
	let vote: VoteWithEnrichedAirbnbOptionsDto | null = null;
	let collaborators: CollaboratorDto[] = [];
	let allUsers: UserDto[] = [];
	let loading = true;
	let error = '';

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
	let newOption = createEmptyOption();
	let addingOption = false;
	let optionError = '';

	// Edit option state
	let editingOptionId: number | null = null;
	let editOption = createEmptyEditOption();
	let updatingOption = false;
	let editOptionError = '';

	onMount(() => {
		loadVoteData();
		shareLink = `${window.location.origin}/vote/${voteId}`;
	});

	function createEmptyOption() {
		return {
			label: '',
			description: '',
			benefits: '',
			disadvantages: '',
			travelTime: 0,
			totalPrice: 0,
			country: '',
			flightNeeded: false,
			airbnbPrice: 0,
			airbnbLink: ''
		};
	}

	function createEmptyEditOption() {
		return {
			label: '',
			description: '',
			benefits: '',
			disadvantages: '',
			travelTime: 0,
			totalPrice: 0,
			country: '',
			flightNeeded: false,
			airbnbPrice: 0
		};
	}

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

	async function handleAddOption() {
		if (!newOption.label.trim() || !newOption.airbnbLink.trim()) {
			optionError = 'Label and Airbnb link are required';
			return;
		}

		// Validate URL
		try {
			new URL(newOption.airbnbLink);
		} catch {
			optionError = 'Invalid Airbnb URL';
			return;
		}

		addingOption = true;
		optionError = '';

		try {
			const voteApi = getVoteApi();

			const optionDto: AirbnbVoteOptionDto = {
				label: newOption.label.trim(),
				description: newOption.description.trim(),
				benefits: newOption.benefits.trim(),
				disadvantages: newOption.disadvantages.trim(),
				travelTime: newOption.travelTime,
				totalPrice: newOption.totalPrice,
				country: newOption.country.trim(),
				flightNeeded: newOption.flightNeeded,
				airbnbPrice: newOption.airbnbPrice,
				airbnbLink: newOption.airbnbLink.trim(),
				airbnbData: {
					description: newOption.description.trim(),
					benefits: newOption.benefits.trim(),
					disadvantages: newOption.disadvantages.trim(),
					travelTime: newOption.travelTime,
					totalPrice: newOption.totalPrice,
					country: newOption.country.trim(),
					flightNeeded: newOption.flightNeeded,
					airbnbPrice: newOption.airbnbPrice,
					airbnbLink: newOption.airbnbLink.trim()
				}
			};

			await voteApi.addVoteOption({
				voteId,
				airbnbVoteOptionDto: optionDto
			});

			// Reload vote data to get the new option
			await loadVoteData();

			newOption = createEmptyOption();
			showAddOption = false;
		} catch (err) {
			optionError = await handleApiError(err);
		} finally {
			addingOption = false;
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
		const option = vote?.options.find(o => o.id === optionId);
		if (!option || !option.data) return;

		editingOptionId = optionId;
		editOption = {
			label: option.label,
			description: option.data.description || '',
			benefits: option.data.benefits || '',
			disadvantages: option.data.disadvantages || '',
			travelTime: option.data.travelTime || 0,
			totalPrice: option.data.totalPrice || 0,
			country: option.data.country || '',
			flightNeeded: option.data.flightNeeded || false,
			airbnbPrice: option.data.airbnbPrice || 0
		};
		editOptionError = '';
		showAddOption = false; // Close add form if open
	}

	function cancelEditOption() {
		editingOptionId = null;
		editOption = createEmptyEditOption();
		editOptionError = '';
	}

	async function handleUpdateOption() {
		if (!editOption.label.trim()) {
			editOptionError = 'Label is required';
			return;
		}

		if (editingOptionId === null) return;

		updatingOption = true;
		editOptionError = '';

		try {
			const voteApi = getVoteApi();

			const updateDto: UpdateVoteOptionDto = {
				label: editOption.label.trim(),
				description: editOption.description.trim(),
				benefits: editOption.benefits.trim(),
				disadvantages: editOption.disadvantages.trim(),
				travelTime: editOption.travelTime,
				totalPrice: editOption.totalPrice,
				country: editOption.country.trim(),
				flightNeeded: editOption.flightNeeded,
				airbnbPrice: editOption.airbnbPrice
			};

			await voteApi.updateVoteOption({
				voteId,
				optionId: editingOptionId,
				updateVoteOptionDto: updateDto
			});

			// Reload vote data to get the updated option
			await loadVoteData();

			cancelEditOption();
		} catch (err) {
			editOptionError = await handleApiError(err);
		} finally {
			updatingOption = false;
		}
	}

	async function handleToggleDone() {
		if (!vote) return;

		try {
			const voteApi = getVoteApi();
			await voteApi.markVoteAsDone({ voteId, done: !vote.done });
			vote.done = !vote.done;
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

	function goToResults() {
		goto(`/votes/${voteId}/results`);
	}

	function handleBack() {
		goto('/');
	}

	// Filter out users who are already collaborators
	$: availableUsers = allUsers.filter(
		user => !collaborators.some(c => c.userId === user.id)
	);
</script>

<div class="min-h-screen bg-gradient-to-br from-gray-900 via-gray-800 to-gray-900 py-8">
	<div class="mx-auto max-w-6xl px-4">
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
			<!-- Header -->
			<div class="mb-8 flex items-start justify-between">
				<div class="flex-1">
					<div class="flex items-center gap-3">
						<h1 class="bg-gradient-to-r from-blue-400 to-purple-500 bg-clip-text text-3xl font-extrabold text-transparent">{vote.title}</h1>
						{#if vote.done}
							<span class="flex items-center gap-1 rounded-full bg-green-900/40 px-3 py-1 text-sm font-bold text-green-400 shadow-lg">
								<svg class="h-4 w-4" fill="currentColor" viewBox="0 0 20 20">
									<path fill-rule="evenodd" d="M10 18a8 8 0 100-16 8 8 0 000 16zm3.707-9.293a1 1 0 00-1.414-1.414L9 10.586 7.707 9.293a1 1 0 00-1.414 1.414l2 2a1 1 0 001.414 0l4-4z" clip-rule="evenodd" />
								</svg>
								Completed
							</span>
						{:else}
							<span class="flex items-center gap-1 rounded-full bg-blue-900/40 px-3 py-1 text-sm font-bold text-blue-400 shadow-lg">
								<svg class="h-4 w-4 animate-pulse" fill="currentColor" viewBox="0 0 20 20">
									<path fill-rule="evenodd" d="M10 18a8 8 0 100-16 8 8 0 000 16zm1-12a1 1 0 10-2 0v4a1 1 0 00.293.707l2.828 2.829a1 1 0 101.415-1.415L11 9.586V6z" clip-rule="evenodd" />
								</svg>
								Active
							</span>
						{/if}
					</div>
					{#if vote.description}
						<p class="mt-2 text-gray-300">{vote.description}</p>
					{/if}
					<div class="mt-3 flex flex-wrap gap-2 text-sm">
						<span class="rounded-lg bg-gray-700/50 px-3 py-1.5 font-medium text-gray-300">
							{vote.voteType === 'RANKING' ? '📊 Ranking Vote' : '✅ Simple Vote'}
						</span>
						{#if vote.allowMultiVote}
							<span class="rounded-lg bg-gray-700/50 px-3 py-1.5 font-medium text-gray-300">Multiple votes allowed</span>
						{/if}
						{#if vote.allowAnonymousVote}
							<span class="rounded-lg bg-gray-700/50 px-3 py-1.5 font-medium text-gray-300">Anonymous voting</span>
						{/if}
					</div>
				</div>
				<div class="flex gap-2">
					<button
						on:click={loadVoteData}
						disabled={loading}
						class="rounded-xl border-2 border-blue-600 bg-blue-600/20 px-4 py-2 text-sm font-semibold text-blue-300 backdrop-blur-sm transition-all duration-300 hover:bg-blue-600/30 disabled:opacity-50"
						title="Reload vote data"
					>
						{loading ? '↻ Reloading...' : '↻ Reload'}
					</button>
					<button
						on:click={handleBack}
						class="rounded-xl border-2 border-gray-600 bg-gray-800/50 px-4 py-2 text-sm font-semibold text-white backdrop-blur-sm transition-all duration-300 hover:border-gray-500 hover:bg-gray-700/50"
					>
						← Back
					</button>
				</div>
			</div>

			<div class="grid gap-6 lg:grid-cols-3">
				<!-- Main Content -->
				<div class="lg:col-span-2 space-y-6">
					<!-- Options -->
					<div class="rounded-2xl border-2 border-gray-700 bg-gradient-to-br from-gray-800/80 to-gray-900/80 p-6 shadow-2xl backdrop-blur-sm">
						<div class="mb-4 flex items-center justify-between">
							<h2 class="text-xl font-bold text-white">Airbnb Options</h2>
							<button
								on:click={() => showAddOption = !showAddOption}
								class="rounded-xl bg-gradient-to-r from-blue-600 to-blue-700 px-4 py-2 text-sm font-bold text-white shadow-lg transition-all duration-300 hover:scale-105 hover:shadow-blue-500/50"
							>
								{showAddOption ? 'Cancel' : '+ Add Option'}
							</button>
						</div>

						{#if showAddOption}
							<div class="mb-6 rounded-xl border-2 border-gray-600 bg-gray-700/30 p-4 backdrop-blur-sm">
								<h3 class="mb-4 font-semibold text-white">Add New Option</h3>

								{#if optionError}
									<div class="mb-4 rounded-xl border-2 border-red-800 bg-red-900/30 p-3 text-center backdrop-blur-sm">
										<p class="text-sm font-semibold text-red-400">{optionError}</p>
									</div>
								{/if}

								<div class="grid gap-4 md:grid-cols-2">
									<div class="md:col-span-2">
										<label class="mb-2 block text-sm font-semibold text-gray-300">Label *</label>
										<input
											type="text"
											bind:value={newOption.label}
											placeholder="e.g., Beach House in Malibu"
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
										/>
									</div>

									<div class="md:col-span-2">
										<label class="mb-2 block text-sm font-semibold text-gray-300">Airbnb Link *</label>
										<input
											type="url"
											bind:value={newOption.airbnbLink}
											placeholder="https://www.airbnb.com/..."
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
										/>
									</div>

									<div class="md:col-span-2">
										<label class="mb-2 block text-sm font-semibold text-gray-300">Description</label>
										<textarea
											bind:value={newOption.description}
											placeholder="Additional details..."
											rows="2"
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
										></textarea>
									</div>

									<div class="md:col-span-2">
										<label class="mb-2 block text-sm font-semibold text-gray-300">Benefits</label>
										<textarea
											bind:value={newOption.benefits}
											placeholder="What are the advantages?"
											rows="2"
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
										></textarea>
									</div>

									<div class="md:col-span-2">
										<label class="mb-2 block text-sm font-semibold text-gray-300">Disadvantages</label>
										<textarea
											bind:value={newOption.disadvantages}
											placeholder="What are the downsides?"
											rows="2"
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
										></textarea>
									</div>

									<div>
										<label class="mb-2 block text-sm font-semibold text-gray-300">Country</label>
										<input
											type="text"
											bind:value={newOption.country}
											placeholder="e.g., USA"
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
										/>
									</div>

									<div>
										<label class="mb-2 block text-sm font-semibold text-gray-300">Travel Time (hours)</label>
										<input
											type="number"
											bind:value={newOption.travelTime}
											placeholder="0"
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
										/>
									</div>

									<div class="flex items-center">
										<label class="flex cursor-pointer items-center">
											<input
												type="checkbox"
												bind:checked={newOption.flightNeeded}
												class="h-4 w-4 cursor-pointer rounded border-gray-600 bg-gray-700 text-blue-600 focus:ring-2 focus:ring-blue-500"
											/>
											<span class="ml-3 text-sm font-medium text-gray-300">Flight needed</span>
										</label>
									</div>

									<div>
										<label class="mb-2 block text-sm font-semibold text-gray-300">Airbnb Price (€)</label>
										<input
											type="number"
											step="0.01"
											bind:value={newOption.airbnbPrice}
											placeholder="0.00"
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
										/>
									</div>

									<div>
										<label class="mb-2 block text-sm font-semibold text-gray-300">Total Price Per Person (€)</label>
										<input
											type="number"
											step="0.01"
											bind:value={newOption.totalPrice}
											placeholder="0.00"
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
										/>
									</div>
								</div>

								<button
									on:click={handleAddOption}
									disabled={addingOption}
									class="mt-4 w-full rounded-xl bg-gradient-to-r from-blue-600 to-blue-700 px-4 py-2 font-bold text-white shadow-lg transition-all duration-300 hover:scale-105 hover:shadow-blue-500/50 disabled:opacity-50 disabled:hover:scale-100"
								>
									{addingOption ? 'Adding...' : 'Add Option'}
								</button>
							</div>
						{/if}

						<div class="space-y-4">
							{#each vote.options as option (option.id)}
								{#if editingOptionId === option.id}
									<!-- Edit Option Form -->
									<div class="rounded-xl border-2 border-blue-600 bg-gradient-to-br from-blue-700/30 to-blue-800/30 p-4 backdrop-blur-sm">
										<h3 class="mb-4 font-semibold text-white">Edit Option</h3>

										{#if editOptionError}
											<div class="mb-4 rounded-xl border-2 border-red-800 bg-red-900/30 p-3 text-center backdrop-blur-sm">
												<p class="text-sm font-semibold text-red-400">{editOptionError}</p>
											</div>
										{/if}

										<div class="grid gap-4 md:grid-cols-2">
											<div class="md:col-span-2">
												<label class="mb-2 block text-sm font-semibold text-gray-300">Label *</label>
												<input
													type="text"
													bind:value={editOption.label}
													placeholder="e.g., Beach House in Malibu"
													class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
												/>
											</div>

											<div class="md:col-span-2">
												<label class="mb-2 block text-sm font-semibold text-gray-300">Description</label>
												<textarea
													bind:value={editOption.description}
													placeholder="Additional details..."
													rows="2"
													class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
												></textarea>
											</div>

											<div class="md:col-span-2">
												<label class="mb-2 block text-sm font-semibold text-gray-300">Benefits</label>
												<textarea
													bind:value={editOption.benefits}
													placeholder="What are the advantages?"
													rows="2"
													class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
												></textarea>
											</div>

											<div class="md:col-span-2">
												<label class="mb-2 block text-sm font-semibold text-gray-300">Disadvantages</label>
												<textarea
													bind:value={editOption.disadvantages}
													placeholder="What are the downsides?"
													rows="2"
													class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
												></textarea>
											</div>

											<div>
												<label class="mb-2 block text-sm font-semibold text-gray-300">Country</label>
												<input
													type="text"
													bind:value={editOption.country}
													placeholder="e.g., USA"
													class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
												/>
											</div>

											<div>
												<label class="mb-2 block text-sm font-semibold text-gray-300">Travel Time (hours)</label>
												<input
													type="number"
													bind:value={editOption.travelTime}
													placeholder="0"
													class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
												/>
											</div>

											<div class="flex items-center">
												<label class="flex cursor-pointer items-center">
													<input
														type="checkbox"
														bind:checked={editOption.flightNeeded}
														class="h-4 w-4 cursor-pointer rounded border-gray-600 bg-gray-700 text-blue-600 focus:ring-2 focus:ring-blue-500"
													/>
													<span class="ml-3 text-sm font-medium text-gray-300">Flight needed</span>
												</label>
											</div>

											<div>
												<label class="mb-2 block text-sm font-semibold text-gray-300">Airbnb Price (€)</label>
												<input
													type="number"
													step="0.01"
													bind:value={editOption.airbnbPrice}
													placeholder="0.00"
													class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
												/>
											</div>

											<div>
												<label class="mb-2 block text-sm font-semibold text-gray-300">Total Price Per Person (€)</label>
												<input
													type="number"
													step="0.01"
													bind:value={editOption.totalPrice}
													placeholder="0.00"
													class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50"
												/>
											</div>
										</div>

										<div class="mt-4 flex gap-2">
											<button
												on:click={handleUpdateOption}
												disabled={updatingOption}
												class="flex-1 rounded-xl bg-gradient-to-r from-blue-600 to-blue-700 px-4 py-2 font-bold text-white shadow-lg transition-all duration-300 hover:scale-105 hover:shadow-blue-500/50 disabled:opacity-50 disabled:hover:scale-100"
											>
												{updatingOption ? 'Updating...' : 'Update Option'}
											</button>
											<button
												on:click={cancelEditOption}
												disabled={updatingOption}
												class="rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 font-semibold text-white backdrop-blur-sm transition-all duration-300 hover:border-gray-500 hover:bg-gray-600/50 disabled:opacity-50"
											>
												Cancel
											</button>
										</div>
									</div>
								{:else}
									<!-- Display Option -->
									<div class="rounded-xl border-2 border-gray-600 bg-gradient-to-br from-gray-700/40 to-gray-800/40 p-4 backdrop-blur-sm transition-all duration-300 hover:border-gray-500">
										<div class="flex items-start justify-between">
											<div class="flex-1">
												<h3 class="text-lg font-semibold text-white">{option.label}</h3>
												{#if option.data}
													<div class="mt-2 space-y-2 text-sm text-gray-300">
														{#if option.data.description}
															<p>{option.data.description}</p>
														{/if}
														{#if option.data.benefits}
															<div>
																<span class="font-medium text-green-400">✓ Benefits:</span>
																<p class="ml-4">{option.data.benefits}</p>
															</div>
														{/if}
														{#if option.data.disadvantages}
															<div>
																<span class="font-medium text-red-400">✗ Disadvantages:</span>
																<p class="ml-4">{option.data.disadvantages}</p>
															</div>
														{/if}
														<div class="flex flex-wrap gap-4">
															{#if option.data.country}
																<span>📍 {option.data.country}</span>
															{/if}
															{#if option.data.travelTime > 0}
																<span>⏱️ {option.data.travelTime} hours</span>
															{/if}
															{#if option.data.airbnbPrice > 0}
																<span>💰 €{option.data.airbnbPrice.toFixed(2)} (Airbnb)</span>
															{/if}
															{#if option.data.totalPrice > 0}
																<span>💵 €{option.data.totalPrice.toFixed(2)} (Per Person)</span>
															{/if}
															{#if option.data.flightNeeded}
																<span>✈️ Flight</span>
															{:else}
																<span>🚗 Car</span>
															{/if}
														</div>
														{#if option.data.airbnbLink && !option.externalData}
															<a
																href={option.data.airbnbLink}
																target="_blank"
																rel="noopener noreferrer"
																class="inline-block text-blue-400 hover:text-blue-300"
															>
																View on Airbnb →
															</a>
														{/if}
													</div>
												{/if}
												<!-- External Airbnb Data -->
												<AirbnbExternalData externalData={option.externalData} optionId={option.id} />
											</div>
											<div class="ml-4 flex gap-2">
												<button
													on:click={() => startEditOption(option.id)}
													class="rounded-lg bg-blue-600 px-3 py-1.5 text-sm font-semibold text-white transition-all hover:bg-blue-700"
													title="Edit option"
												>
													✏️
												</button>
												<button
													on:click={() => handleDeleteOption(option.id)}
													class="rounded-lg bg-red-600 px-3 py-1.5 text-sm font-semibold text-white transition-all hover:bg-red-700"
													title="Delete option"
												>
													🗑️
												</button>
											</div>
										</div>
									</div>
								{/if}
							{:else}
								<p class="text-center text-gray-400">No options added yet</p>
							{/each}
						</div>
					</div>
				</div>

				<!-- Sidebar -->
				<div class="space-y-6">
					<!-- Vote Now Button - Always visible for creators and collaborators -->
					<div class="rounded-2xl border-2 border-green-500 bg-gradient-to-br from-green-600/90 to-emerald-600/90 p-6 shadow-2xl backdrop-blur-sm">
						<h2 class="mb-2 text-xl font-bold text-white">Ready to vote?</h2>
						<p class="mb-4 text-sm text-green-50">Cast your vote or see how others have voted</p>
						<button
							on:click={() => goto(`/vote/${voteId}`)}
							class="w-full rounded-xl bg-white px-6 py-3 text-lg font-bold text-green-600 shadow-lg transition-all duration-300 hover:scale-105 hover:bg-green-50 hover:shadow-xl active:scale-95"
						>
							🗳️ Vote Now →
						</button>
					</div>

					<!-- Actions -->
					{#if vote.isCreator}
						<div class="rounded-2xl border-2 border-gray-700 bg-gradient-to-br from-gray-800/80 to-gray-900/80 p-6 shadow-2xl backdrop-blur-sm">
							<h2 class="mb-4 text-lg font-bold text-white">Actions</h2>
							<div class="space-y-3">
								<button
									on:click={handleToggleDone}
									class="w-full rounded-xl bg-gradient-to-r from-blue-600 to-blue-700 px-4 py-2 font-bold text-white shadow-lg transition-all duration-300 hover:scale-105 hover:shadow-blue-500/50"
								>
									{vote.done ? 'Reopen Vote' : 'Mark as Done'}
								</button>
								<button
									on:click={goToResults}
									class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 font-semibold text-white backdrop-blur-sm transition-all duration-300 hover:border-gray-500 hover:bg-gray-600/50"
								>
									📊 View Results
								</button>
								{#if vote.voteType === 'RANKING'}
									<button
										on:click={() => goto(`/votes/${voteId}/analysis`)}
										class="w-full rounded-xl border-2 border-purple-600 bg-purple-600/20 px-4 py-2 font-semibold text-purple-300 backdrop-blur-sm transition-all duration-300 hover:border-purple-500 hover:bg-purple-600/30"
									>
										📈 Statistical Analysis
									</button>
								{/if}
							</div>
						</div>
					{/if}

					<!-- Share Link -->
					<div class="rounded-2xl border-2 border-gray-700 bg-gradient-to-br from-gray-800/80 to-gray-900/80 p-6 shadow-2xl backdrop-blur-sm">
						<h2 class="mb-4 text-lg font-bold text-white">Share Vote</h2>
						<p class="mb-3 text-sm text-gray-300">Share this link with others to let them vote:</p>
						<div class="flex gap-2">
							<input
								type="text"
								value={shareLink}
								readonly
								class="flex-1 rounded-xl border-2 border-gray-600 bg-gray-700/50 px-3 py-2 text-sm text-white"
							/>
							<button
								on:click={copyShareLink}
								class="rounded-xl bg-gradient-to-r from-blue-600 to-blue-700 px-4 py-2 text-sm font-bold text-white shadow-lg transition-all duration-300 hover:scale-105 hover:shadow-blue-500/50"
							>
								{linkCopied ? '✓' : 'Copy'}
							</button>
						</div>
					</div>

					<!-- Collaborators -->
					{#if vote.isCreator}
						<div class="rounded-2xl border-2 border-gray-700 bg-gradient-to-br from-gray-800/80 to-gray-900/80 p-6 shadow-2xl backdrop-blur-sm">
							<div class="mb-4 flex items-center justify-between">
								<h2 class="text-lg font-bold text-white">Collaborators</h2>
								<button
									on:click={() => showAddCollaborator = !showAddCollaborator}
									class="rounded-xl bg-gradient-to-r from-blue-600 to-blue-700 px-3 py-1 text-sm font-bold text-white shadow-lg transition-all duration-300 hover:scale-105"
								>
									{showAddCollaborator ? 'Cancel' : '+ Add'}
								</button>
							</div>

							{#if showAddCollaborator}
								<div class="mb-4 rounded-lg border border-gray-600 bg-gray-700/50 p-3">
									{#if collaboratorError}
										<div class="mb-3 rounded-lg border border-red-800 bg-red-900/20 p-2 text-sm text-red-400">
											{collaboratorError}
										</div>
									{/if}
									<select
										bind:value={selectedUserId}
										class="mb-3 w-full rounded-lg border border-gray-600 bg-gray-700 px-3 py-2 text-sm text-white focus:border-transparent focus:outline-none focus:ring-2 focus:ring-blue-500"
									>
										<option value="">Select a user...</option>
										{#each availableUsers as user}
											<option value={user.id}>{user.username} ({user.email})</option>
										{/each}
									</select>
									<button
										on:click={handleAddCollaborator}
										disabled={addingCollaborator || !selectedUserId}
										class="w-full rounded-lg bg-blue-600 px-4 py-2 text-sm font-semibold text-white transition-colors duration-200 hover:bg-blue-700 disabled:bg-gray-600"
									>
										{addingCollaborator ? 'Adding...' : 'Add Collaborator'}
									</button>
								</div>
							{/if}

							<div class="space-y-2">
								{#each collaborators as collaborator}
									<div class="flex items-center justify-between rounded-lg bg-gray-700/50 px-3 py-2">
										<div>
											<p class="text-sm font-medium text-white">{collaborator.username}</p>
											<p class="text-xs text-gray-400">{collaborator.email}</p>
										</div>
										<button
											on:click={() => handleRemoveCollaborator(collaborator.id)}
											class="rounded bg-red-600 px-2 py-1 text-xs text-white hover:bg-red-700"
										>
											Remove
										</button>
									</div>
								{:else}
									<p class="text-center text-sm text-gray-400">No collaborators yet</p>
								{/each}
							</div>
						</div>
					{/if}
				</div>
			</div>
		{/if}
	</div>
</div>
