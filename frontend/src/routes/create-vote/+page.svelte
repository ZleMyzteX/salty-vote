<script lang="ts">
	import { goto } from '$app/navigation';
	import { getEnrichedVoteApi, getVoteApi, handleApiError } from '$lib/apiHelpers';
	import CoverPictureField from '$lib/CoverPictureField.svelte';
	import type { PictureDraft } from '$lib/coverPicture';
	import { saveCoverPicture } from '$lib/saveCoverPicture';
	import ListingPriceField from '$lib/ListingPriceField.svelte';
	import LinkDatesHint from '$lib/LinkDatesHint.svelte';
	import Icon from '$lib/ui/Icon.svelte';
	import PageHeader from '$lib/ui/PageHeader.svelte';
	import { isoToDate, toStayDates, vacationDatesError, type StayDates } from '$lib/listingDates';
	import type { CreateAirbnbVoteDto, AirbnbVoteOptionDto } from '../../generated/models';

	// Vote option interface
	interface VoteOption {
		// Never sent. Keeps each option's fields and listing check together when another one is removed
		key: number;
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
		// Saved separately, after the vote
		picture: PictureDraft;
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

	let nextOptionKey = 0;

	function createEmptyOption(): VoteOption {
		return {
			key: nextOptionKey++,
			label: '',
			description: '',
			benefits: '',
			disadvantages: '',
			travelTime: 0,
			totalPrice: 0,
			country: '',
			flightNeeded: false,
			airbnbPrice: 0,
			airbnbLink: '',
			picture: { kind: 'keep' }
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
			error = 'Every option needs both a label and a listing link (or remove it)';
			return false;
		}

		// Validate URLs
		for (const opt of validOptions) {
			try {
				new URL(opt.airbnbLink);
			} catch {
				error = `Invalid listing link for option "${opt.label}"`;
				return false;
			}
		}

		return true;
	}

	/** The vote exists by now, so a failure is only reported: creating it again would make a second one */
	async function savePictures(voteId: number, pictures: PictureDraft[]) {
		if (pictures.every((picture) => picture.kind === 'keep')) return;
		try {
			const vote = await getEnrichedVoteApi().getEnrichedAirbnbVote({ voteId });
			// Options are saved in the order of the form, so their ids have it too
			const optionIds = vote.options.map((option) => option.id).sort((a, b) => a - b);
			for (const [index, picture] of pictures.entries()) await saveCoverPicture(voteId, optionIds[index], picture);
		} catch (err) {
			alert(`The vote was created, but its pictures were not saved: ${await handleApiError(err)}`);
		}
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
			const filledOptions = options.filter(opt => opt.label.trim() && opt.airbnbLink.trim());
			const validOptions = filledOptions.map((opt, index): AirbnbVoteOptionDto => ({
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

			await savePictures(response.voteId, filledOptions.map(opt => opt.picture));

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
</script>

<div class="page max-w-3xl">
	<PageHeader
		title="Create vote"
		subtitle="Compare vacation rentals and let others help decide."
		back={{ href: '/', label: 'All votes' }}
	/>

	<form on:submit={handleSubmit} class="space-y-10">
		<section class="space-y-5">
			<h2 class="section-title">About the vote</h2>
			<div>
				<label for="title" class="field-label">Title *</label>
				<input
					id="title"
					type="text"
					bind:value={title}
					placeholder="e.g. Where should we go for our next vacation?"
					disabled={loading}
					class="field"
				/>
			</div>
			<div>
				<label for="description" class="field-label">Description (optional)</label>
				<textarea
					id="description"
					bind:value={description}
					placeholder="Add more details about this vote"
					disabled={loading}
					rows="3"
					class="field"
				></textarea>
			</div>
		</section>

		<fieldset class="min-w-0">
			<legend class="section-title mb-5">Vacation dates (optional)</legend>
			<div class="grid gap-4 sm:grid-cols-2">
				<label class="block min-w-0">
					<span class="field-label">From</span>
					<input type="date" bind:value={vacationStart} disabled={loading} class="field" />
				</label>
				<label class="block min-w-0">
					<span class="field-label">To</span>
					<input type="date" bind:value={vacationEnd} disabled={loading} class="field" />
				</label>
			</div>
		</fieldset>

		<section>
			<h2 class="section-title mb-5">Voting</h2>
			<div class="grid gap-5 sm:grid-cols-2 sm:gap-4">
				<div>
					<label for="voteType" class="field-label">Vote type *</label>
					<select id="voteType" bind:value={voteType} disabled={loading} class="field">
						<option value="RANKING">Ranking</option>
					</select>
				</div>
				<label class="flex min-h-11 items-start gap-3 sm:pt-7">
					<input type="checkbox" bind:checked={communityVote} disabled={loading} class="checkbox mt-0.5" />
					<span class="text-sm">
						<span class="block font-medium">Community vote</span>
						<span class="block text-muted">Everyone can add entries; you can edit all</span>
					</span>
				</label>
			</div>
		</section>

		<section>
			<h2 class="section-title">Options</h2>
			<p class="mt-1 text-sm text-muted">
				{communityVote ? 'Optional: leave empty and let everyone add their own later' : 'Optional: you and your collaborators can add more later'}
			</p>

			<div class="mt-5 space-y-4">
				{#each options as option, index (option.key)}
					<div class="card p-4 sm:p-5" role="group" aria-labelledby="option-title-{index}">
						<div class="mb-3 flex items-center justify-between">
							<h3 id="option-title-{index}" class="text-lg font-semibold">Option {index + 1}</h3>
							<button
								type="button"
								on:click={() => removeOption(index)}
								disabled={loading}
								aria-label="Remove option {index + 1}"
								class="btn btn-danger -mr-3 px-3"
							>
								Remove
							</button>
						</div>

						<div class="space-y-4">
							<label class="block">
								<span class="field-label">Label *</span>
								<input
									type="text"
									bind:value={option.label}
									placeholder="e.g. Cozy cabin in the mountains"
									disabled={loading}
									class="field"
								/>
							</label>
							<div>
								<label class="block">
									<span class="field-label">Listing link *</span>
									<input
										type="url"
										bind:value={option.airbnbLink}
										placeholder="Airbnb, Novasol or Booking.com link"
										disabled={loading}
										class="field"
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

							<div>
								<span class="field-label">Cover picture</span>
								<CoverPictureField bind:draft={option.picture} disabled={loading} />
							</div>

							<div class="grid gap-4 sm:grid-cols-2">
								<ListingPriceField link={option.airbnbLink} bind:price={option.airbnbPrice} disabled={loading} />
								<label class="block">
									<span class="field-label">Total price per person (€)</span>
									<input type="number" step="0.01" bind:value={option.totalPrice} placeholder="0.00" disabled={loading} class="field" />
								</label>
								<label class="block">
									<span class="field-label">Country</span>
									<input type="text" bind:value={option.country} placeholder="e.g. Switzerland" disabled={loading} class="field" />
								</label>
								<label class="block">
									<span class="field-label">Travel time (hours)</span>
									<input type="number" bind:value={option.travelTime} placeholder="0" disabled={loading} class="field" />
								</label>
							</div>
							<label class="inline-flex min-h-11 items-center gap-3 text-sm">
								<input type="checkbox" bind:checked={option.flightNeeded} disabled={loading} class="checkbox" />
								Flight needed
							</label>

							<label class="block">
								<span class="field-label">Description</span>
								<textarea bind:value={option.description} placeholder="Add details about this option" disabled={loading} rows="2" class="field"></textarea>
							</label>

							<label class="block">
								<span class="field-label">Benefits</span>
								<textarea bind:value={option.benefits} placeholder="What are the advantages of this option?" disabled={loading} rows="2" class="field"></textarea>
							</label>

							<label class="block">
								<span class="field-label">Disadvantages</span>
								<textarea bind:value={option.disadvantages} placeholder="What are the downsides of this option?" disabled={loading} rows="2" class="field"></textarea>
							</label>
						</div>
					</div>
				{/each}

				<button type="button" on:click={addOption} disabled={loading} class="btn btn-secondary">
					<Icon name="plus" /> {options.length ? 'Add another option' : 'Add option'}
				</button>
			</div>
		</section>

		<div class="space-y-4 border-t border-line pt-6">
			<!-- Next to the button, so the outcome is visible at the end of a long form -->
			{#if error}<p role="alert" class="note note-bad">{error}</p>{/if}
			{#if success}<p role="status" class="note">Vote created. Opening it now…</p>{/if}
			<button type="submit" disabled={loading || success} class="btn btn-primary btn-lg w-full sm:w-auto">
				{loading ? 'Creating vote…' : 'Create vote'}
			</button>
		</div>
	</form>
</div>
