<script lang="ts">
	import { goto } from '$app/navigation';
	import { page } from '$app/stores';
	import { onMount } from 'svelte';
	import { getVoteSubmissionApi, getEnrichedVoteApi, handleApiError } from '$lib/apiHelpers';
	import AirbnbExternalData from '$lib/AirbnbExternalData.svelte';
	import ListingStatusDot from '$lib/ListingStatusDot.svelte';
	import type { VoteDetailedResultsDto, VoteWithEnrichedAirbnbOptionsDto } from '../../../../generated/models';

	// Get vote ID from URL
	$: voteId = parseInt($page.params.id ?? '0');

	// State
	let results: VoteDetailedResultsDto | null = null;
	let vote: VoteWithEnrichedAirbnbOptionsDto | null = null;
	let loading = true;
	let error = '';

	// Analysis results
	interface AnalysisResult {
		optionId: number;
		label: string;
		score: number;
		details: string;
	}

	interface SatisfactionMetrics {
		optionId: number;
		label: string;
		averageSatisfaction: number;
		highSatisfaction: number; // % of voters who ranked it top 3
		topChoice: number; // % of voters who ranked it #1
		lowSatisfaction: number; // % of voters who ranked it bottom 3
		borda: number;
		condorcet: boolean;
		condorcetWins: number;
		approvalScore: number; // % appearing in top half of rankings
	}

	let bordaResults: AnalysisResult[] = [];
	let condorcetWinner: AnalysisResult | null = null;
	let condorcetResults: AnalysisResult[] = [];
	let satisfactionMetrics: SatisfactionMetrics[] = [];
	let instantRunoffWinner: AnalysisResult | null = null;
	let instantRunoffRounds: Array<{round: number, eliminated: string, votes: Map<number, number>}> = [];

	onMount(() => {
		loadResults();
	});

	async function loadResults() {
		loading = true;
		error = '';

		try {
			const submissionApi = getVoteSubmissionApi();
			const enrichedVoteApi = getEnrichedVoteApi();

			const [resultsData, voteData] = await Promise.all([
				submissionApi.getDetailedVoteResults({ voteId }),
				enrichedVoteApi.getEnrichedAirbnbVote({ voteId })
			]);

			results = resultsData;
			vote = voteData;

			if (results && results.voteType === 'RANKING') {
				performAnalysis();
			}

		} catch (err) {
			error = await handleApiError(err);
		} finally {
			loading = false;
		}
	}

	function getOptionById(optionId: number) {
		return vote?.options.find(o => o.id === optionId);
	}

	function performAnalysis() {
		if (!results || results.voteType !== 'RANKING') return;

		calculateBordaCount();
		calculateCondorcetWinner();
		calculateSatisfactionMetrics();
		calculateInstantRunoff();
	}

	// One ballot per voter, mapping every option to its position, so the numbers agree with the results page.
	// Positions are renumbered because deleted options leave gaps, and an option the voter did not rank,
	// because it was added after they voted, counts as last place.
	function getBallots(): Map<number, number>[] {
		if (!results) return [];

		const optionIds = results.results.map(r => r.optionId);

		return results.individualVoters.map(voter => {
			const ranked = voter.rankings
				.filter(r => optionIds.includes(r.optionId) && r.rank !== undefined)
				.sort((a, b) => (a.rank || 0) - (b.rank || 0));
			const ballot = new Map(optionIds.map(optionId => [optionId, optionIds.length]));
			ranked.forEach((ranking, index) => ballot.set(ranking.optionId, index + 1));
			return ballot;
		});
	}

	// Borda Count: Assigns points based on ranking position
	function calculateBordaCount() {
		if (!results) return;

		const optionScores = new Map<number, number>();
		const optionLabels = new Map(results.results.map(r => [r.optionId, r.label]));
		const numOptions = results.results.length;

		getBallots().forEach(ballot => {
			ballot.forEach((rank, optionId) => {
				optionScores.set(optionId, (optionScores.get(optionId) || 0) + numOptions - rank);
			});
		});

		bordaResults = Array.from(optionScores.entries())
			.map(([optionId, score]) => ({
				optionId,
				label: optionLabels.get(optionId) || '',
				score,
				details: `${score} Borda points`
			}))
			.sort((a, b) => b.score - a.score);
	}

	// Condorcet Method: Winner that beats all others in head-to-head comparisons
	function calculateCondorcetWinner() {
		if (!results) return;

		const options = results.results.map(r => r.optionId);
		const wins = new Map<number, number>();
		const labels = new Map<number, string>();

		results.results.forEach(r => {
			wins.set(r.optionId, 0);
			labels.set(r.optionId, r.label);
		});

		const ballots = getBallots();

		// Compare each pair of options
		for (let i = 0; i < options.length; i++) {
			for (let j = i + 1; j < options.length; j++) {
				const option1 = options[i];
				const option2 = options[j];

				let option1Wins = 0;
				let option2Wins = 0;

				ballots.forEach(ballot => {
					const rank1 = ballot.get(option1);
					const rank2 = ballot.get(option2);

					if (rank1 !== undefined && rank2 !== undefined) {
						if (rank1 < rank2) option1Wins++;
						else if (rank2 < rank1) option2Wins++;
					}
				});

				if (option1Wins > option2Wins) {
					wins.set(option1, (wins.get(option1) || 0) + 1);
				} else if (option2Wins > option1Wins) {
					wins.set(option2, (wins.get(option2) || 0) + 1);
				}
			}
		}

		condorcetResults = Array.from(wins.entries())
			.map(([optionId, score]) => ({
				optionId,
				label: labels.get(optionId) || '',
				score,
				details: `Wins ${score} of ${options.length - 1} head-to-head matchups`
			}))
			.sort((a, b) => b.score - a.score);

		// A Condorcet winner beats all others
		if (condorcetResults.length > 0 && condorcetResults[0].score === options.length - 1) {
			condorcetWinner = condorcetResults[0];
		}
	}

	// Comprehensive satisfaction metrics
	function calculateSatisfactionMetrics() {
		if (!results) return;

		const metrics = new Map<number, {
			label: string;
			totalRank: number;
			count: number;
			topChoices: number;
			top3: number;
			bottom3: number;
			topHalf: number;
			condorcetWins: number;
		}>();

		const numOptions = results.results.length;
		const halfPoint = Math.ceil(numOptions / 2);

		// Initialize metrics
		results.results.forEach(r => {
			metrics.set(r.optionId, {
				label: r.label,
				totalRank: 0,
				count: 0,
				topChoices: 0,
				top3: 0,
				bottom3: 0,
				topHalf: 0,
				condorcetWins: 0
			});
		});

		// Collect ranking data
		getBallots().forEach(ballot => {
			ballot.forEach((rank, optionId) => {
				const metric = metrics.get(optionId);
				if (metric) {
					metric.totalRank += rank;
					metric.count++;
					if (rank === 1) metric.topChoices++;
					if (rank <= 3) metric.top3++;
					if (rank > numOptions - 3) metric.bottom3++;
					if (rank <= halfPoint) metric.topHalf++;
				}
			});
		});

		// Add Condorcet wins
		condorcetResults.forEach(r => {
			const metric = metrics.get(r.optionId);
			if (metric) {
				metric.condorcetWins = r.score;
			}
		});

		const totalVoters = results.totalSubmissions;

		satisfactionMetrics = Array.from(metrics.entries())
			.map(([optionId, metric]) => ({
				optionId,
				label: metric.label,
				averageSatisfaction: metric.count > 0 ? (numOptions + 1 - metric.totalRank / metric.count) / numOptions * 100 : 0,
				highSatisfaction: totalVoters > 0 ? (metric.top3 / totalVoters) * 100 : 0,
				topChoice: totalVoters > 0 ? (metric.topChoices / totalVoters) * 100 : 0,
				lowSatisfaction: totalVoters > 0 ? (metric.bottom3 / totalVoters) * 100 : 0,
				borda: bordaResults.find(b => b.optionId === optionId)?.score || 0,
				condorcet: condorcetWinner?.optionId === optionId,
				condorcetWins: metric.condorcetWins,
				approvalScore: totalVoters > 0 ? (metric.topHalf / totalVoters) * 100 : 0
			}))
			.sort((a, b) => b.averageSatisfaction - a.averageSatisfaction);
	}

	// Instant Runoff Voting (IRV) / Ranked Choice Voting
	function calculateInstantRunoff() {
		if (!results) return;

		const rounds: Array<{round: number, eliminated: string, votes: Map<number, number>}> = [];
		const remainingOptions = new Set(results.results.map(r => r.optionId));
		const optionLabels = new Map(results.results.map(r => [r.optionId, r.label]));

		let roundNum = 1;

		while (remainingOptions.size > 1) {
			const firstChoiceVotes = new Map<number, number>();

			// Initialize counts
			remainingOptions.forEach(optionId => {
				firstChoiceVotes.set(optionId, 0);
			});

			// Count first-choice votes among remaining options
			results.individualVoters.forEach(voter => {
				const sortedRankings = voter.rankings
					.filter(r => remainingOptions.has(r.optionId) && r.rank !== undefined)
					.sort((a, b) => (a.rank || 0) - (b.rank || 0));

				if (sortedRankings.length > 0) {
					const topChoice = sortedRankings[0].optionId;
					firstChoiceVotes.set(topChoice, (firstChoiceVotes.get(topChoice) || 0) + 1);
				}
			});

			// Check for majority winner
			const totalVotes = results.totalSubmissions;
			const majority = totalVotes / 2;

			for (const [optionId, votes] of firstChoiceVotes.entries()) {
				if (votes > majority) {
					instantRunoffWinner = {
						optionId,
						label: optionLabels.get(optionId) || '',
						score: votes,
						details: `Won in round ${roundNum} with ${votes} votes (${(votes/totalVotes*100).toFixed(1)}%)`
					};
					rounds.push({
						round: roundNum,
						eliminated: `Winner: ${optionLabels.get(optionId)}`,
						votes: new Map(firstChoiceVotes)
					});
					instantRunoffRounds = rounds;
					return;
				}
			}

			// Find option with fewest votes to eliminate
			let minVotes = Infinity;
			let eliminateOption = -1;

			firstChoiceVotes.forEach((votes, optionId) => {
				if (votes < minVotes) {
					minVotes = votes;
					eliminateOption = optionId;
				}
			});

			if (eliminateOption !== -1) {
				rounds.push({
					round: roundNum,
					eliminated: optionLabels.get(eliminateOption) || '',
					votes: new Map(firstChoiceVotes)
				});
				remainingOptions.delete(eliminateOption);
			}

			roundNum++;

			// Safety check
			if (roundNum > 20) break;
		}

		// If we exit the loop, the last remaining option wins
		if (remainingOptions.size === 1) {
			const winnerId = Array.from(remainingOptions)[0];
			instantRunoffWinner = {
				optionId: winnerId,
				label: optionLabels.get(winnerId) || '',
				score: 0,
				details: `Last option remaining after ${roundNum - 1} rounds`
			};
		}

		instantRunoffRounds = rounds;
	}

	function handleBack() {
		goto(`/votes/${voteId}`);
	}

	function getColorClass(index: number): string {
		if (index === 0) return 'border-purple-500 bg-gradient-to-br from-purple-900/40 to-purple-800/20';
		if (index === 1) return 'border-cyan-500 bg-gradient-to-br from-cyan-900/40 to-cyan-800/20';
		if (index === 2) return 'border-amber-700 bg-gradient-to-br from-amber-900/40 to-amber-800/20';
		return 'border-gray-600 bg-gradient-to-br from-gray-700/50 to-gray-800/50';
	}

	function getBadgeClass(index: number): string {
		if (index === 0) return 'bg-gradient-to-r from-purple-500 to-purple-600';
		if (index === 1) return 'bg-gradient-to-r from-cyan-500 to-cyan-600';
		if (index === 2) return 'bg-gradient-to-r from-amber-700 to-amber-900';
		return 'bg-gradient-to-r from-gray-500 to-gray-600';
	}

	function getTextClass(index: number): string {
		if (index === 0) return 'text-purple-400';
		if (index === 1) return 'text-cyan-400';
		if (index === 2) return 'text-amber-600';
		return 'text-gray-300';
	}
</script>

<div class="min-h-screen bg-gradient-to-br from-gray-900 via-gray-800 to-gray-900 py-4 sm:py-8">
	<div class="mx-auto max-w-7xl px-3 sm:px-4">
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
					<p class="mt-4 text-gray-400">Loading statistical analysis...</p>
				</div>
			</div>
		{:else if error}
			<div class="rounded-2xl border-2 border-red-800 bg-red-900/20 p-4 sm:p-6 text-center backdrop-blur-sm">
				<div class="mb-3 text-3xl sm:text-4xl">⚠️</div>
				<p class="text-sm sm:text-base font-semibold text-red-400">{error}</p>
				<button
					on:click={handleBack}
					class="mt-4 rounded-xl bg-gray-700 px-4 py-2 text-sm sm:text-base text-white transition-all hover:bg-gray-600"
				>
					Go Back
				</button>
			</div>
		{:else if results && results.voteType !== 'RANKING'}
			<div class="rounded-2xl border-2 border-yellow-800 bg-yellow-900/20 p-4 sm:p-6 text-center backdrop-blur-sm">
				<div class="mb-3 text-3xl sm:text-4xl">ℹ️</div>
				<p class="text-sm sm:text-base font-semibold text-yellow-400">
					Statistical analysis is only available for ranking votes.
				</p>
				<button
					on:click={handleBack}
					class="mt-4 rounded-xl bg-gray-700 px-4 py-2 text-sm sm:text-base text-white transition-all hover:bg-gray-600"
				>
					Go Back
				</button>
			</div>
		{:else if results}
			<!-- Header -->
			<div class="mb-6 sm:mb-8">
				<div class="mb-3 sm:mb-4 flex flex-col gap-2 sm:flex-row sm:items-center sm:gap-3">
					<button
						on:click={handleBack}
						class="text-gray-300 transition-colors hover:text-white text-sm sm:text-base self-start"
					>
						← Back to Vote
					</button>
					<button
						on:click={loadResults}
						disabled={loading}
						class="rounded-xl border-2 border-blue-600 bg-blue-600/20 px-3 py-1.5 text-xs sm:text-sm font-semibold text-blue-300 backdrop-blur-sm transition-all duration-300 hover:bg-blue-600/30 disabled:opacity-50 self-start"
						title="Reload analysis"
					>
						{loading ? '↻ Reloading...' : '↻ Reload'}
					</button>
				</div>

				<div>
					<h1 class="bg-gradient-to-r from-blue-400 to-purple-500 bg-clip-text text-2xl sm:text-4xl font-extrabold text-transparent">
						Statistical Analysis
					</h1>
					<h2 class="mt-2 text-xl sm:text-2xl text-white font-bold">{results.title}</h2>
					<p class="mt-2 text-sm sm:text-base text-gray-300">
						🗳️ {results.totalSubmissions} {results.totalSubmissions === 1 ? 'vote' : 'votes'} analyzed using multiple voting theory methods
					</p>
				</div>
			</div>

			{#if results.totalSubmissions === 0}
				<div class="rounded-2xl border-2 border-yellow-800 bg-yellow-900/20 p-4 sm:p-6 text-center backdrop-blur-sm">
					<div class="mb-2 text-3xl sm:text-4xl">📭</div>
					<p class="text-sm sm:text-base text-yellow-400 font-semibold">No votes have been submitted yet.</p>
				</div>
			{:else}
				<!-- Overall Satisfaction Metrics -->
				<div class="mb-6 sm:mb-8 rounded-2xl border-2 border-gray-700 bg-gradient-to-br from-gray-800/80 to-gray-900/80 p-4 sm:p-6 md:p-8 shadow-2xl backdrop-blur-sm">
					<h2 class="mb-4 sm:mb-6 text-xl sm:text-2xl font-bold bg-gradient-to-r from-blue-400 to-purple-500 bg-clip-text text-transparent">
						🎯 Comprehensive Satisfaction Analysis
					</h2>
					<p class="mb-4 sm:mb-6 text-sm sm:text-base text-gray-300">
						This analysis combines multiple metrics to identify which option would satisfy the most people overall.
					</p>

					<div class="space-y-3 sm:space-y-4">
						{#each satisfactionMetrics as metric, index}
							{@const option = getOptionById(metric.optionId)}
							<div class="group rounded-xl border-2 transition-all duration-300 hover:scale-[1.01] hover:shadow-xl p-3 sm:p-4 md:p-5 {getColorClass(index)}">
								<div class="relative">
									<div class="mb-3 flex flex-col lg:flex-row lg:items-start lg:justify-between gap-3">
										<div class="flex items-start gap-2 sm:gap-3 flex-1 min-w-0">
											<div class="flex h-8 w-8 sm:h-10 sm:w-10 flex-shrink-0 items-center justify-center rounded-full font-bold text-white shadow-lg text-sm sm:text-base {getBadgeClass(index)}">
												#{index + 1}
											</div>
											<div class="flex-1 min-w-0">
												<div class="flex items-center gap-2 flex-wrap mb-2">
													<h3 class="text-base sm:text-lg font-bold text-white break-words">{metric.label}</h3>
													<ListingStatusDot availability={option?.availability} link={option?.data?.airbnbLink} />
													{#if metric.condorcet}
														<span class="inline-flex items-center gap-1 rounded-full bg-gradient-to-r from-green-500 to-green-600 px-2 py-0.5 text-xs font-bold text-white shadow-md" title="Condorcet Winner: Beats all other options in head-to-head comparisons">
															👑 Condorcet
														</span>
													{/if}
												</div>

												<!-- Metrics Grid -->
												<div class="grid grid-cols-2 sm:grid-cols-3 lg:grid-cols-4 gap-2 sm:gap-3 mb-3">
													<!-- Average Satisfaction -->
													<div class="rounded-lg bg-gray-800/50 p-2 sm:p-3 backdrop-blur-sm">
														<div class="text-xs text-gray-400 mb-1">Avg Satisfaction</div>
														<div class="text-base sm:text-lg font-bold {getTextClass(index)}">
															{metric.averageSatisfaction.toFixed(1)}%
														</div>
													</div>

													<!-- Top Choice -->
													<div class="rounded-lg bg-gray-800/50 p-2 sm:p-3 backdrop-blur-sm">
														<div class="text-xs text-gray-400 mb-1">#1 Choice</div>
														<div class="text-base sm:text-lg font-bold text-purple-400">
															{metric.topChoice.toFixed(1)}%
														</div>
													</div>

													<!-- High Satisfaction (Top 3) -->
													<div class="rounded-lg bg-gray-800/50 p-2 sm:p-3 backdrop-blur-sm">
														<div class="text-xs text-gray-400 mb-1">Top 3 Picks</div>
														<div class="text-base sm:text-lg font-bold text-green-400">
															{metric.highSatisfaction.toFixed(1)}%
														</div>
													</div>

													<!-- Approval Score -->
													<div class="rounded-lg bg-gray-800/50 p-2 sm:p-3 backdrop-blur-sm">
														<div class="text-xs text-gray-400 mb-1">Approval</div>
														<div class="text-base sm:text-lg font-bold text-blue-400">
															{metric.approvalScore.toFixed(1)}%
														</div>
													</div>

													<!-- Borda Count -->
													<div class="rounded-lg bg-gray-800/50 p-2 sm:p-3 backdrop-blur-sm">
														<div class="text-xs text-gray-400 mb-1">Borda Points</div>
														<div class="text-base sm:text-lg font-bold text-cyan-400">
															{metric.borda}
														</div>
													</div>

													<!-- Condorcet Wins -->
													<div class="rounded-lg bg-gray-800/50 p-2 sm:p-3 backdrop-blur-sm">
														<div class="text-xs text-gray-400 mb-1">Head-to-Head</div>
														<div class="text-base sm:text-lg font-bold text-yellow-400">
															{metric.condorcetWins}/{satisfactionMetrics.length - 1}
														</div>
													</div>

													<!-- Low Satisfaction -->
													<div class="rounded-lg bg-gray-800/50 p-2 sm:p-3 backdrop-blur-sm">
														<div class="text-xs text-gray-400 mb-1">Bottom 3</div>
														<div class="text-base sm:text-lg font-bold text-red-400">
															{metric.lowSatisfaction.toFixed(1)}%
														</div>
													</div>
												</div>

												<!-- Option Details -->
												{#if option?.data}
													<div class="mt-2 sm:mt-3 space-y-1">
														{#if option.data.description}
															<p class="text-xs sm:text-sm text-gray-300 break-words">{option.data.description}</p>
														{/if}
														<div class="flex flex-wrap gap-2 text-xs sm:text-sm text-gray-300">
															{#if option.data.country}
																<span class="whitespace-nowrap">📍 {option.data.country}</span>
															{/if}
															{#if option.data.travelTime > 0}
																<span class="whitespace-nowrap">⏱️ {option.data.travelTime} hours</span>
															{/if}
															{#if option.data.airbnbPrice > 0}
																<span class="whitespace-nowrap">💰 €{option.data.airbnbPrice.toFixed(2)}</span>
															{/if}
															{#if option.data.totalPrice > 0}
																<span class="whitespace-nowrap">💵 €{option.data.totalPrice.toFixed(2)}/person</span>
															{/if}
														</div>
													</div>
												{/if}

												<!-- External Data -->
												{#if option}
													<AirbnbExternalData externalData={option.externalData} optionId={metric.optionId} />
												{/if}
											</div>
										</div>
									</div>

									<!-- Progress Bar for Average Satisfaction -->
									<div class="mt-3 h-2.5 sm:h-3 overflow-hidden rounded-full bg-gray-600/50 backdrop-blur-sm">
										<div
											class="h-full rounded-full transition-all duration-500 {getBadgeClass(index)}"
											style="width: {metric.averageSatisfaction}%"
										></div>
									</div>
								</div>
							</div>
						{/each}
					</div>
				</div>

				<!-- Voting Methods Grid -->
				<div class="grid grid-cols-1 lg:grid-cols-2 gap-6 sm:gap-8 mb-6 sm:mb-8">
					<!-- Borda Count -->
					<div class="rounded-2xl border-2 border-gray-700 bg-gradient-to-br from-gray-800/80 to-gray-900/80 p-4 sm:p-6 shadow-2xl backdrop-blur-sm">
						<h2 class="mb-3 sm:mb-4 text-lg sm:text-xl font-bold bg-gradient-to-r from-cyan-400 to-blue-500 bg-clip-text text-transparent">
							🏆 Borda Count Method
						</h2>
						<p class="mb-4 text-xs sm:text-sm text-gray-300">
							Assigns points based on ranking position. More points = higher preference across all voters.
						</p>

						<div class="space-y-2 sm:space-y-3">
							{#each bordaResults as result, index}
								<div class="rounded-lg border-2 p-3 transition-all hover:scale-[1.02] {getColorClass(index)}">
									<div class="flex items-center justify-between gap-2">
										<div class="flex items-center gap-2 flex-1 min-w-0">
											<span class="flex h-6 w-6 sm:h-7 sm:w-7 flex-shrink-0 items-center justify-center rounded-full text-xs font-bold text-white {getBadgeClass(index)}">
												{index + 1}
											</span>
											<span class="font-semibold text-white text-sm sm:text-base break-words">{result.label}</span>
										</div>
										<span class="text-sm sm:text-base font-bold {getTextClass(index)} flex-shrink-0">
											{result.score} pts
										</span>
									</div>
								</div>
							{/each}
						</div>
					</div>

					<!-- Condorcet Method -->
					<div class="rounded-2xl border-2 border-gray-700 bg-gradient-to-br from-gray-800/80 to-gray-900/80 p-4 sm:p-6 shadow-2xl backdrop-blur-sm">
						<h2 class="mb-3 sm:mb-4 text-lg sm:text-xl font-bold bg-gradient-to-r from-purple-400 to-pink-500 bg-clip-text text-transparent">
							⚔️ Condorcet Method
						</h2>
						<p class="mb-4 text-xs sm:text-sm text-gray-300">
							Finds the option that would win against each other option in a head-to-head comparison.
						</p>

						{#if condorcetWinner}
							<div class="mb-4 rounded-xl border-2 border-green-500 bg-gradient-to-br from-green-900/40 to-green-800/20 p-4 text-center">
								<div class="text-2xl sm:text-3xl mb-2">👑</div>
								<div class="font-bold text-white text-base sm:text-lg mb-1">{condorcetWinner.label}</div>
								<div class="text-xs sm:text-sm text-green-400">{condorcetWinner.details}</div>
							</div>
						{:else}
							<div class="mb-4 rounded-xl border-2 border-yellow-800 bg-yellow-900/20 p-4 text-center">
								<div class="text-xs sm:text-sm text-yellow-400">No clear Condorcet winner (no option beats all others)</div>
							</div>
						{/if}

						<div class="space-y-2 sm:space-y-3">
							{#each condorcetResults as result, index}
								<div class="rounded-lg border-2 p-3 transition-all hover:scale-[1.02] {getColorClass(index)}">
									<div class="flex items-center justify-between gap-2">
										<div class="flex items-center gap-2 flex-1 min-w-0">
											<span class="flex h-6 w-6 sm:h-7 sm:w-7 flex-shrink-0 items-center justify-center rounded-full text-xs font-bold text-white {getBadgeClass(index)}">
												{index + 1}
											</span>
											<span class="font-semibold text-white text-sm sm:text-base break-words">{result.label}</span>
										</div>
										<span class="text-xs sm:text-sm font-bold {getTextClass(index)} flex-shrink-0">
											{result.score}/{condorcetResults.length - 1} wins
										</span>
									</div>
								</div>
							{/each}
						</div>
					</div>
				</div>

				<!-- Instant Runoff Voting -->
				{#if instantRunoffWinner}
					<div class="rounded-2xl border-2 border-gray-700 bg-gradient-to-br from-gray-800/80 to-gray-900/80 p-4 sm:p-6 md:p-8 shadow-2xl backdrop-blur-sm">
						<h2 class="mb-3 sm:mb-4 text-lg sm:text-xl font-bold bg-gradient-to-r from-amber-400 to-orange-500 bg-clip-text text-transparent">
							🔄 Instant Runoff Voting (Ranked Choice)
						</h2>
						<p class="mb-4 sm:mb-6 text-xs sm:text-sm text-gray-300">
							Eliminates options with the fewest first-choice votes one by one, redistributing votes until a majority winner emerges.
						</p>

						<!-- Winner -->
						<div class="mb-4 sm:mb-6 rounded-xl border-2 border-amber-500 bg-gradient-to-br from-amber-900/40 to-amber-800/20 p-4 sm:p-6 text-center">
							<div class="text-2xl sm:text-3xl mb-2">🏅</div>
							<div class="font-bold text-white text-base sm:text-lg mb-1">{instantRunoffWinner.label}</div>
							<div class="text-xs sm:text-sm text-amber-400">{instantRunoffWinner.details}</div>
						</div>

						<!-- Rounds -->
						{#if instantRunoffRounds.length > 0}
							<h3 class="mb-3 text-sm sm:text-base font-semibold text-white">Elimination Rounds:</h3>
							<div class="space-y-2 sm:space-y-3">
								{#each instantRunoffRounds as round}
									<div class="rounded-lg border border-gray-600 bg-gray-800/50 p-3 sm:p-4 backdrop-blur-sm">
										<div class="mb-2 flex flex-col sm:flex-row sm:items-center sm:justify-between gap-2">
											<span class="font-semibold text-white text-sm sm:text-base">Round {round.round}</span>
											<span class="text-xs sm:text-sm text-gray-400">
												{round.eliminated.startsWith('Winner:') ? '✅' : '❌'} {round.eliminated}
											</span>
										</div>
										<div class="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-2">
											{#each Array.from(round.votes.entries()).sort((a, b) => b[1] - a[1]) as [optionId, votes]}
												{@const optionLabel = vote?.options.find(o => o.id === optionId)?.label || `Option ${optionId}`}
												<div class="flex items-center justify-between rounded bg-gray-700/50 px-2 py-1 text-xs sm:text-sm">
													<span class="text-gray-300 truncate">{optionLabel}</span>
													<span class="ml-2 font-bold text-white flex-shrink-0">{votes}</span>
												</div>
											{/each}
										</div>
									</div>
								{/each}
							</div>
						{/if}
					</div>
				{/if}

				<!-- Methodology Explanation -->
				<div class="mt-6 sm:mt-8 rounded-2xl border-2 border-blue-700 bg-gradient-to-br from-blue-900/20 to-blue-800/10 p-4 sm:p-6 backdrop-blur-sm">
					<h3 class="mb-3 sm:mb-4 text-base sm:text-lg font-bold text-blue-400">📚 Understanding the Methods</h3>
					<div class="space-y-3 sm:space-y-4 text-xs sm:text-sm text-gray-300">
						<div>
							<h4 class="font-semibold text-white mb-1">Comprehensive Satisfaction Analysis</h4>
							<p>Combines multiple metrics to identify the option that would satisfy the most people. Considers average ranking position, top preferences, approval ratings, and head-to-head performance.</p>
						</div>
						<div>
							<h4 class="font-semibold text-white mb-1">Borda Count</h4>
							<p>Each ranking position awards points (1st place = most points). Total points determine the winner. Good for measuring overall preference intensity.</p>
						</div>
						<div>
							<h4 class="font-semibold text-white mb-1">Condorcet Method</h4>
							<p>Compares each option against every other in head-to-head matchups. A Condorcet winner beats all others in pairwise comparisons. Best for finding consensus choices.</p>
						</div>
						<div>
							<h4 class="font-semibold text-white mb-1">Instant Runoff (Ranked Choice)</h4>
							<p>Options with fewest first-choice votes are eliminated and their votes redistributed. Continues until one option has a majority. Ensures the winner has broad support.</p>
						</div>
						<div>
							<h4 class="font-semibold text-white mb-1">Key Metrics</h4>
							<ul class="list-disc list-inside space-y-1 ml-2">
								<li><strong>Average Satisfaction:</strong> How well the option performs on average (normalized to 0-100%)</li>
								<li><strong>#1 Choice:</strong> Percentage of voters who ranked it first</li>
								<li><strong>Top 3 Picks:</strong> Percentage who ranked it in their top 3</li>
								<li><strong>Approval:</strong> Percentage who ranked it in the top half</li>
								<li><strong>Head-to-Head:</strong> Number of pairwise victories</li>
							</ul>
							<p class="mt-2">An option added after someone voted counts as their last place, except in Instant Runoff, where their vote never transfers to it.</p>
						</div>
					</div>
				</div>
			{/if}
		{/if}
	</div>
</div>

