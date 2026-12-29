<script lang="ts">
	import { goto } from '$app/navigation';
	import { getVoteApi, handleApiError } from '$lib/apiHelpers';
	import LinkDatesHint from '$lib/LinkDatesHint.svelte';
	import { isoToDate, toStayDates, vacationDatesError, type StayDates } from '$lib/listingDates';
	import type { CreateAirbnbVoteDto, AirbnbVoteOptionDto } from '../../generated/models';

	// Vote option interface
	interface VoteOption {
		label: string;
		description: string;
		benefits: string;
		disadvantages: string;
		travelTime: number;
		totalPrice: number;
		country: string;
		flightNeeded: boolean;
		airbnbPrice: number;
		airbnbLink: string;
	}

	// Form state
	let title = '';
	let description = '';
	// ISO days, empty when not set
	let vacationStart = '';
	let vacationEnd = '';
	let voteType: 'RANKING';
	let allowMultiVote = false;
	let allowAnonymousVote = false;
	// Community votes: everyone can add (and edit) their own entries
	let communityVote = true;
	// Options are optional: others can add theirs later from the vote page
	let options: VoteOption[] = [];

	// UI state
	let loading = false;
	let error = '';
	let success = false;
	let createdVoteId: number | null = null;

	// Null while the dates are incomplete, so the link hints ignore them until then
	$: vacationDates = toStayDates(vacationStart, vacationEnd);

	function useAsVacationDates(dates: StayDates) {
		vacationStart = dates.checkIn;
		vacationEnd = dates.checkOut;
	}

	function createEmptyOption(): VoteOption {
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

	function addOption() {
		options = [...options, createEmptyOption()];
	}

	function removeOption(index: number) {
		options = options.filter((_, i) => i !== index);
	}

	/**
	 * Validates the vote creation form
	 */
	function validateForm(): boolean {
		error = '';

		if (!title.trim()) {
			error = 'Title is required';
			return false;
		}

		const datesError = vacationDatesError(vacationStart, vacationEnd);
		if (datesError) {
			error = datesError;
			return false;
		}

		// Completely empty options are ignored; half-filled ones are an error
		const filledOptions = options.filter(opt => opt.label.trim() || opt.airbnbLink.trim());
		const validOptions = filledOptions.filter(opt => opt.label.trim() && opt.airbnbLink.trim());

		if (validOptions.length < filledOptions.length) {
			error = 'Every option needs both a label and an Airbnb link (or remove it)';
			return false;
		}

		// Validate URLs
		for (const opt of validOptions) {
			try {
				new URL(opt.airbnbLink);
			} catch {
				error = `Invalid Airbnb URL for option "${opt.label}"`;
				return false;
			}
		}

		return true;
	}

	async function handleSubmit(event: Event) {
		event.preventDefault();

		if (!validateForm()) {
			return;
		}

		loading = true;
		error = '';

		try {
			const voteApi = getVoteApi();

			// Filter out empty options and convert to DTO format
			const validOptions = options
				.filter(opt => opt.label.trim() && opt.airbnbLink.trim())
				.map((opt, index): AirbnbVoteOptionDto => ({
					label: opt.label.trim(),
					description: opt.description.trim(),
					benefits: opt.benefits.trim(),
					disadvantages: opt.disadvantages.trim(),
					travelTime: opt.travelTime,
					totalPrice: opt.totalPrice,
					country: opt.country.trim(),
					flightNeeded: opt.flightNeeded,
					airbnbPrice: opt.airbnbPrice,
					airbnbLink: opt.airbnbLink.trim(),
					airbnbData: {
						description: opt.description.trim(),
						benefits: opt.benefits.trim(),
						disadvantages: opt.disadvantages.trim(),
						travelTime: opt.travelTime,
						totalPrice: opt.totalPrice,
						country: opt.country.trim(),
						flightNeeded: opt.flightNeeded,
						airbnbPrice: opt.airbnbPrice,
						airbnbLink: opt.airbnbLink.trim()
					}
				}));

			const voteCreation: CreateAirbnbVoteDto = {
				title: title.trim(),
				description: description.trim() || undefined,
				vacationStart: isoToDate(vacationStart) ?? undefined,
				vacationEnd: isoToDate(vacationEnd) ?? undefined,
				voteType,
				allowMultiVote,
				allowAnonymousVote,
				communityVote,
				done: false,
				options: validOptions
			};

			// Create the vote
			const response = await voteApi.createNewAirbnbVote({
				createAirbnbVoteDto: voteCreation
			});

			success = true;
			createdVoteId = response.voteId;

			// Redirect to vote management page after a short delay
			setTimeout(() => {
				goto(`/votes/${createdVoteId}`);
			}, 1500);

		} catch (err) {
			error = await handleApiError(err);
		} finally {
			loading = false;
		}
	}

	function handleBack() {
		goto('/');
	}
</script>

<div class="min-h-screen bg-gradient-to-br from-gray-900 via-gray-800 to-gray-900 py-8">
	<div class="mx-auto max-w-6xl px-4">
		<!-- Header -->
		<div class="mb-8 flex items-center justify-between">
			<div>
				<h1 class="mb-2 bg-gradient-to-r from-blue-400 to-purple-500 bg-clip-text text-4xl font-extrabold text-transparent">
					Create Airbnb Vote
				</h1>
				<p class="mt-1 text-gray-300">Compare vacation rentals and let others help decide</p>
			</div>
			<button
				type="button"
				on:click={handleBack}
				class="rounded-xl border-2 border-gray-600 bg-gray-800/50 px-4 py-2 text-sm font-semibold text-white backdrop-blur-sm transition-all duration-300 hover:border-gray-500 hover:bg-gray-700/50"
			>
				← Back
			</button>
		</div>

		<!-- Main Form Card -->
		<div class="rounded-2xl border-2 border-gray-700 bg-gradient-to-br from-gray-800/80 to-gray-900/80 p-8 shadow-2xl backdrop-blur-sm">
			{#if success}
				<div
					class="mb-6 rounded-xl border-2 border-green-800 bg-green-900/30 p-4 text-center backdrop-blur-sm"
				>
					<div class="mb-2 text-3xl">✅</div>
					<p class="text-sm font-semibold text-green-400">Vote created successfully! Redirecting...</p>
				</div>
			{/if}

			{#if error}
				<div
					class="mb-6 rounded-xl border-2 border-red-800 bg-red-900/30 p-4 text-center backdrop-blur-sm"
				>
					<div class="mb-2 text-3xl">⚠️</div>
					<p class="text-sm font-semibold text-red-400">{error}</p>
				</div>
			{/if}

			<form on:submit={handleSubmit} class="space-y-6">
				<!-- Title -->
				<div>
					<label for="title" class="mb-2 block text-sm font-semibold text-gray-300">
						Vote Title *
					</label>
					<input
						id="title"
						type="text"
						bind:value={title}
						placeholder="e.g., Where should we go for our next vacation?"
						disabled={loading}
						class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-3 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50 disabled:opacity-50"
					/>
				</div>

				<!-- Description -->
				<div>
					<label for="description" class="mb-2 block text-sm font-semibold text-gray-300">
						Description (optional)
					</label>
					<textarea
						id="description"
						bind:value={description}
						placeholder="Add more details about this vote..."
						disabled={loading}
						rows="3"
						class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-3 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50 disabled:opacity-50"
					></textarea>
				</div>

				<!-- Vacation dates -->
				<fieldset>
					<legend class="mb-2 block text-sm font-semibold text-gray-300">Vacation dates (optional)</legend>
					<div class="grid gap-4 sm:grid-cols-2">
						<div>
							<label for="vacationStart" class="mb-1 block text-xs text-gray-400">From</label>
							<input
								id="vacationStart"
								type="date"
								bind:value={vacationStart}
								disabled={loading}
								class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-3 text-white transition-all [color-scheme:dark] focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50 disabled:opacity-50"
							/>
						</div>
						<div>
							<label for="vacationEnd" class="mb-1 block text-xs text-gray-400">To</label>
							<input
								id="vacationEnd"
								type="date"
								bind:value={vacationEnd}
								disabled={loading}
								class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-3 text-white transition-all [color-scheme:dark] focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50 disabled:opacity-50"
							/>
						</div>
					</div>
				</fieldset>

				<div class="grid gap-6 md:grid-cols-2">
					<!-- Vote Type -->
					<div>
						<label for="voteType" class="mb-2 block text-sm font-semibold text-gray-300">
							Vote Type *
						</label>
						<select
							id="voteType"
							bind:value={voteType}
							disabled={loading}
							class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-3 text-white transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50 disabled:opacity-50"
						>
							<option value="RANKING">Ranking Vote</option>
						</select>
					</div>

					<!-- Community Vote -->
					<div class="flex items-center">
						<label class="flex cursor-pointer items-start">
							<input
								type="checkbox"
								bind:checked={communityVote}
								disabled={loading}
								class="mt-1 h-4 w-4 cursor-pointer rounded border-gray-600 bg-gray-700 text-blue-600 focus:ring-2 focus:ring-blue-500"
							/>
							<span class="ml-3">
								<span class="block text-sm font-semibold text-gray-300">Community vote</span>
								<span class="block text-xs text-gray-400">Everyone can add their own entries; you can edit all</span>
							</span>
						</label>
					</div>
				</div>

				<!-- Airbnb Options Section -->
				<div class="rounded-xl border-2 border-gray-700 bg-gray-700/20 p-6 backdrop-blur-sm">
					<div class="mb-4 flex items-center justify-between">
						<div>
							<h3 class="text-lg font-bold text-white">Airbnb Options</h3>
							<p class="text-xs text-gray-400">
								{communityVote ? 'Optional: leave empty and let everyone add their own later' : 'Optional: you and your collaborators can add more later'}
							</p>
						</div>
					</div>

					<div class="space-y-6">
						{#each options as option, index}
							<div class="rounded-xl border-2 border-gray-600 bg-gradient-to-br from-gray-800/60 to-gray-900/60 p-6 backdrop-blur-sm">
								<div class="mb-4 flex items-center justify-between">
									<h4 class="font-semibold text-white">Option {index + 1}</h4>
									<button
										type="button"
										on:click={() => removeOption(index)}
										disabled={loading}
										class="rounded-lg bg-red-600 px-3 py-1.5 text-sm font-semibold text-white transition-all hover:bg-red-700 disabled:opacity-50"
									>
										Remove
									</button>
								</div>

								<div class="grid gap-4 md:grid-cols-2">
									<!-- Label -->
									<div class="md:col-span-2">
										<label class="mb-2 block text-sm font-semibold text-gray-300">
											Label *
										</label>
										<input
											type="text"
											bind:value={option.label}
											placeholder="e.g., Cozy Cabin in the Mountains"
											disabled={loading}
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50 disabled:opacity-50"
										/>
									</div>

									<!-- Airbnb Link -->
									<div class="md:col-span-2">
										<label class="block">
											<span class="mb-2 block text-sm font-semibold text-gray-300">
												Airbnb Link *
											</span>
											<input
												type="url"
												bind:value={option.airbnbLink}
												placeholder="https://www.airbnb.com/..."
												disabled={loading}
												class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50 disabled:opacity-50"
											/>
										</label>
										<LinkDatesHint
											link={option.airbnbLink}
											{vacationDates}
											disabled={loading}
											onLinkChange={(link) => (options[index].airbnbLink = link)}
											onUseAsVacationDates={useAsVacationDates}
										/>
									</div>

									<!-- Description -->
									<div class="md:col-span-2">
										<label class="mb-2 block text-sm font-semibold text-gray-300">
											Description
										</label>
										<textarea
											bind:value={option.description}
											placeholder="Add details about this option..."
											disabled={loading}
											rows="2"
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50 disabled:opacity-50"
										></textarea>
									</div>

									<!-- Benefits -->
									<div class="md:col-span-2">
										<label class="mb-2 block text-sm font-semibold text-gray-300">
											Benefits
										</label>
										<textarea
											bind:value={option.benefits}
											placeholder="What are the advantages of this option?"
											disabled={loading}
											rows="2"
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50 disabled:opacity-50"
										></textarea>
									</div>

									<!-- Disadvantages -->
									<div class="md:col-span-2">
										<label class="mb-2 block text-sm font-semibold text-gray-300">
											Disadvantages
										</label>
										<textarea
											bind:value={option.disadvantages}
											placeholder="What are the downsides of this option?"
											disabled={loading}
											rows="2"
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50 disabled:opacity-50"
										></textarea>
									</div>

									<!-- Country -->
									<div>
										<label class="mb-2 block text-sm font-semibold text-gray-300">
											Country
										</label>
										<input
											type="text"
											bind:value={option.country}
											placeholder="e.g., Switzerland"
											disabled={loading}
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50 disabled:opacity-50"
										/>
									</div>

									<!-- Travel Time -->
									<div>
										<label class="mb-2 block text-sm font-semibold text-gray-300">
											Travel Time (hours)
										</label>
										<input
											type="number"
											bind:value={option.travelTime}
											placeholder="0"
											disabled={loading}
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50 disabled:opacity-50"
										/>
									</div>

									<!-- Flight Needed -->
									<div class="flex items-center">
										<label class="flex cursor-pointer items-center">
											<input
												type="checkbox"
												bind:checked={option.flightNeeded}
												disabled={loading}
												class="h-4 w-4 cursor-pointer rounded border-gray-600 bg-gray-700 text-blue-600 focus:ring-2 focus:ring-blue-500 focus:ring-offset-0"
											/>
											<span class="ml-3 text-sm font-medium text-gray-300">Flight needed</span>
										</label>
									</div>

									<!-- Airbnb Price -->
									<div>
										<label class="mb-2 block text-sm font-semibold text-gray-300">
											Airbnb Price (€)
										</label>
										<input
											type="number"
											step="0.01"
											bind:value={option.airbnbPrice}
											placeholder="0.00"
											disabled={loading}
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50 disabled:opacity-50"
										/>
									</div>

									<!-- Total Price -->
									<div>
										<label class="mb-2 block text-sm font-semibold text-gray-300">
											Total Price Per Person (€)
										</label>
										<input
											type="number"
											step="0.01"
											bind:value={option.totalPrice}
											placeholder="0.00"
											disabled={loading}
											class="w-full rounded-xl border-2 border-gray-600 bg-gray-700/50 px-4 py-2 text-white placeholder-gray-400 transition-all focus:border-blue-500 focus:outline-none focus:ring-2 focus:ring-blue-500/50 disabled:opacity-50"
										/>
									</div>
								</div>
							</div>
						{/each}
					</div>

					<button
						type="button"
						on:click={addOption}
						disabled={loading}
						class="mt-4 w-full rounded-xl border-2 border-dashed border-gray-600 bg-gray-700/30 px-4 py-3 text-sm font-semibold text-gray-300 transition-all duration-300 hover:border-blue-500 hover:bg-gray-700/50 hover:text-blue-400 disabled:opacity-50"
					>
						+ Add Another Option
					</button>
				</div>

				<!-- Submit Button -->
				<button
					type="submit"
					disabled={loading}
					class="w-full rounded-xl bg-gradient-to-r from-blue-600 to-blue-700 px-4 py-3 font-bold text-white shadow-lg transition-all duration-300 hover:scale-105 hover:shadow-blue-500/50 disabled:cursor-not-allowed disabled:opacity-50 disabled:hover:scale-100"
				>
					{#if loading}
						<span class="inline-flex items-center">
							<svg
								class="-ml-1 mr-3 h-5 w-5 animate-spin text-white"
								xmlns="http://www.w3.org/2000/svg"
								fill="none"
								viewBox="0 0 24 24"
							>
								<circle
									class="opacity-25"
									cx="12"
									cy="12"
									r="10"
									stroke="currentColor"
									stroke-width="4"
								></circle>
								<path
									class="opacity-75"
									fill="currentColor"
									d="M4 12a8 8 0 018-8V0C5.373 0 0 5.373 0 12h4zm2 5.291A7.962 7.962 0 014 12H0c0 3.042 1.135 5.824 3 7.938l3-2.647z"
								></path>
							</svg>
							Creating Vote...
						</span>
					{:else}
						Create Vote
					{/if}
				</button>
			</form>
		</div>
	</div>
</div>

