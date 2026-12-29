import type {
  IndividualVoterDto,
  VoteDetailedResultsDto,
} from "../../generated/models";

export interface OptionScore {
  optionId: number;
  label: string;
  score: number;
}

export interface OptionMetrics {
  optionId: number;
  label: string;
  /** 100% when everyone ranks it first */
  averageSatisfaction: number;
  /** % of voters who ranked it top 3 */
  highSatisfaction: number;
  /** % of voters who ranked it first */
  topChoice: number;
  /** % of voters who ranked it bottom 3 */
  lowSatisfaction: number;
  /** % of voters who ranked it in the top half */
  approvalScore: number;
  borda: number;
  condorcetWins: number;
}

export interface RunoffRound {
  round: number;
  votes: Map<number, number>;
  /** Exactly one of the two is set */
  eliminatedId?: number;
  winnerId?: number;
}

export interface RunoffWinner {
  optionId: number;
  label: string;
  details: string;
}

export interface Analysis {
  voters: number;
  /** Best average satisfaction first */
  metrics: OptionMetrics[];
  borda: OptionScore[];
  condorcet: OptionScore[];
  condorcetWinner: OptionScore | null;
  /** preferences.get(a).get(b): voters who put a above b */
  preferences: Map<number, Map<number, number>>;
  runoffWinner: RunoffWinner | null;
  runoffRounds: RunoffRound[];
  /** Everyone who could win the runoff, depending on how ties for the fewest votes are broken */
  runoffCandidates: number[];
}

type Ballot = Map<number, number>;

/** The options a voter ranked, best first. The position counts, because deleted options leave gaps in the ranks. */
export function rankedOptions(
  voter: IndividualVoterDto,
  optionIds: number[]
): number[] {
  return voter.rankings
    .filter((r) => optionIds.includes(r.optionId) && r.rank !== undefined)
    .sort((a, b) => (a.rank || 0) - (b.rank || 0))
    .map((r) => r.optionId);
}

/** Null when there is nothing to analyse. */
export function analyse(results: VoteDetailedResultsDto): Analysis | null {
  if (
    results.voteType !== "RANKING" ||
    results.totalSubmissions === 0 ||
    results.results.length === 0
  ) {
    return null;
  }

  const ballots = getBallots(results);
  const borda = bordaCount(results, ballots);
  const preferences = countPreferences(results, ballots);
  const condorcet = headToHeadWins(results, preferences);
  // A Condorcet winner beats all others
  const condorcetWinner =
    condorcet[0].score === results.results.length - 1 ? condorcet[0] : null;

  return {
    voters: results.totalSubmissions,
    metrics: satisfactionMetrics(results, ballots, borda, condorcet),
    borda,
    condorcet,
    condorcetWinner,
    preferences,
    ...instantRunoff(results),
    runoffCandidates: possibleRunoffWinners(results),
  };
}

// One ballot per voter, mapping every option to its position, so the numbers agree with the results page.
// An option the voter did not rank, because it was added after they voted, counts as last place.
function getBallots(results: VoteDetailedResultsDto): Ballot[] {
  const optionIds = results.results.map((r) => r.optionId);
  return results.individualVoters.map((voter) => {
    const ballot = new Map(optionIds.map((id) => [id, optionIds.length]));
    rankedOptions(voter, optionIds).forEach((id, index) =>
      ballot.set(id, index + 1)
    );
    return ballot;
  });
}

function bordaCount(
  results: VoteDetailedResultsDto,
  ballots: Ballot[]
): OptionScore[] {
  const numOptions = results.results.length;
  return results.results
    .map(({ optionId, label }) => ({
      optionId,
      label,
      score: ballots.reduce(
        (sum, ballot) => sum + numOptions - ballot.get(optionId)!,
        0
      ),
    }))
    .sort((a, b) => b.score - a.score);
}

function countPreferences(
  results: VoteDetailedResultsDto,
  ballots: Ballot[]
): Map<number, Map<number, number>> {
  const ids = results.results.map((r) => r.optionId);
  return new Map(
    ids.map((a) => [
      a,
      new Map(
        ids
          .filter((b) => b !== a)
          .map((b) => [
            b,
            ballots.filter((ballot) => ballot.get(a)! < ballot.get(b)!).length,
          ])
      ),
    ])
  );
}

function headToHeadWins(
  results: VoteDetailedResultsDto,
  preferences: Map<number, Map<number, number>>
): OptionScore[] {
  return results.results
    .map(({ optionId, label }) => ({
      optionId,
      label,
      score: [...preferences.get(optionId)!].filter(
        ([other, votes]) => votes > preferences.get(other)!.get(optionId)!
      ).length,
    }))
    .sort((a, b) => b.score - a.score);
}

function satisfactionMetrics(
  results: VoteDetailedResultsDto,
  ballots: Ballot[],
  borda: OptionScore[],
  condorcet: OptionScore[]
): OptionMetrics[] {
  const numOptions = results.results.length;
  const halfPoint = Math.ceil(numOptions / 2);
  const scoreIn = (scores: OptionScore[], id: number) =>
    scores.find((s) => s.optionId === id)?.score ?? 0;

  return results.results
    .map(({ optionId, label }) => {
      const ranks = ballots.map((ballot) => ballot.get(optionId)!);
      const total = ranks.reduce((sum, rank) => sum + rank, 0);
      const share = (matches: (rank: number) => boolean) =>
        (ranks.filter(matches).length / results.totalSubmissions) * 100;
      return {
        optionId,
        label,
        averageSatisfaction:
          ranks.length > 0
            ? ((numOptions + 1 - total / ranks.length) / numOptions) * 100
            : 0,
        highSatisfaction: share((rank) => rank <= 3),
        topChoice: share((rank) => rank === 1),
        lowSatisfaction: share((rank) => rank > numOptions - 3),
        approvalScore: share((rank) => rank <= halfPoint),
        borda: scoreIn(borda, optionId),
        condorcetWins: scoreIn(condorcet, optionId),
      };
    })
    .sort((a, b) => b.averageSatisfaction - a.averageSatisfaction);
}

// Unlike in the ballots, an option the voter did not rank never gets their vote here
function countFirstChoices(
  rankings: number[][],
  remaining: Set<number>
): Map<number, number> {
  const votes = new Map([...remaining].map((id) => [id, 0]));
  rankings.forEach((ranking) => {
    const choice = ranking.find((id) => remaining.has(id));
    if (choice !== undefined) votes.set(choice, votes.get(choice)! + 1);
  });
  return votes;
}

/** Instant runoff voting, also called ranked choice voting */
function instantRunoff(
  results: VoteDetailedResultsDto
): Pick<Analysis, "runoffWinner" | "runoffRounds"> {
  const optionIds = results.results.map((r) => r.optionId);
  const labels = new Map(results.results.map((r) => [r.optionId, r.label]));
  const rankings = results.individualVoters.map((voter) =>
    rankedOptions(voter, optionIds)
  );
  const totalVotes = results.totalSubmissions;
  const remaining = new Set(optionIds);
  const rounds: RunoffRound[] = [];

  while (remaining.size > 1 && rounds.length < 20) {
    const round = rounds.length + 1;
    const votes = countFirstChoices(rankings, remaining);

    const majority = [...votes].find(([, count]) => count > totalVotes / 2);
    if (majority) {
      const [optionId, count] = majority;
      rounds.push({ round, votes, winnerId: optionId });
      return {
        runoffWinner: {
          optionId,
          label: labels.get(optionId) || "",
          details: `Won in round ${round} with ${count} of ${totalVotes} votes (${(
            (count / totalVotes) *
            100
          ).toFixed(1)}%)`,
        },
        runoffRounds: rounds,
      };
    }

    // On a tie for the fewest votes the one listed first goes
    const fewest = Math.min(...votes.values());
    const eliminatedId = [...votes].find(([, count]) => count === fewest)![0];
    rounds.push({ round, votes, eliminatedId });
    remaining.delete(eliminatedId);
  }

  if (remaining.size > 1) return { runoffWinner: null, runoffRounds: rounds };
  const [optionId] = remaining;
  return {
    runoffWinner: {
      optionId,
      label: labels.get(optionId) || "",
      details: `Last option left after ${rounds.length} ${
        rounds.length === 1 ? "round" : "rounds"
      }`,
    },
    runoffRounds: rounds,
  };
}

// The runoff above breaks ties by list order, so a winner may owe the win to that alone
function possibleRunoffWinners(results: VoteDetailedResultsDto): number[] {
  const optionIds = results.results.map((r) => r.optionId);
  const rankings = results.individualVoters.map((voter) =>
    rankedOptions(voter, optionIds)
  );
  const winners = new Set<number>();
  const seen = new Set<string>();

  function play(remaining: number[]) {
    const key = remaining.join();
    // The limit keeps a page with very many tied options responsive
    if (seen.has(key) || seen.size > 2000) return;
    seen.add(key);

    const votes = countFirstChoices(rankings, new Set(remaining));
    const counts = [...votes.values()];
    const most = Math.max(...counts);
    if (remaining.length === 1 || most > results.totalSubmissions / 2) {
      winners.add(remaining.find((id) => votes.get(id) === most)!);
      return;
    }
    if (most === 0) {
      remaining.forEach((id) => winners.add(id));
      return;
    }
    const fewest = Math.min(...counts);
    if (fewest === 0) {
      // Nobody's vote moves when these go, so their order does not matter
      play(remaining.filter((id) => votes.get(id)! > 0));
      return;
    }
    remaining
      .filter((id) => votes.get(id) === fewest)
      .forEach((out) => play(remaining.filter((id) => id !== out)));
  }

  play(optionIds);
  return optionIds.filter((id) => winners.has(id));
}
