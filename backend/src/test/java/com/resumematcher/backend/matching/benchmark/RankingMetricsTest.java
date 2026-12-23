package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import java.util.List;
import java.util.Set;

import com.resumematcher.backend.matching.benchmark.RankingMetrics.Candidate;
import com.resumematcher.backend.matching.benchmark.RankingMetrics.SetCounts;
import org.junit.jupiter.api.Test;

class RankingMetricsTest {

	private static Candidate c(String id, int relevance, int score) {
		return new Candidate(id, relevance, score);
	}

	@Test
	void perfectOrderingScoresOne() {
		List<Candidate> ranked = List.of(c("a", 3, 90), c("b", 2, 60), c("c", 0, 10));
		assertThat(RankingMetrics.ndcgAt(ranked, 3)).isCloseTo(1, within(1e-12));
		assertThat(RankingMetrics.reciprocalRank(ranked, 2)).isEqualTo(1);
		assertThat(RankingMetrics.pairwiseOrdering(ranked)).containsExactly(3, 3);
	}

	@Test
	void reversedOrderingIsPenalized() {
		List<Candidate> ranked = List.of(c("a", 3, 10), c("b", 0, 90));
		// DCG = 0 * 1 + 7 / log2(3); ideal = 7.
		assertThat(RankingMetrics.ndcgAt(ranked, 2)).isCloseTo(1 / (Math.log(3) / Math.log(2)), within(1e-12));
		assertThat(RankingMetrics.reciprocalRank(ranked, 2)).isEqualTo(0.5);
		assertThat(RankingMetrics.pairwiseOrdering(ranked)).containsExactly(0, 1);
	}

	@Test
	void tiesAreTheExpectationOverRandomOrder() {
		// One strong and one unrelated candidate tied: either order is equally likely.
		List<Candidate> tied = List.of(c("a", 3, 50), c("b", 0, 50));
		double expectedNdcgAt1 = 0.5; // the strong one is first half the time
		assertThat(RankingMetrics.ndcgAt(tied, 1)).isCloseTo(expectedNdcgAt1, within(1e-12));
		assertThat(RankingMetrics.reciprocalRank(tied, 2)).isCloseTo(0.5 * 1 + 0.5 * 0.5, within(1e-12));
		assertThat(RankingMetrics.pairwiseOrdering(tied)).containsExactly(0.5, 1);
		// Input order must not matter.
		assertThat(RankingMetrics.ndcgAt(List.of(tied.get(1), tied.get(0)), 1)).isCloseTo(expectedNdcgAt1, within(1e-12));
	}

	@Test
	void reciprocalRankWithTwoRelevantInAGroupOfThree() {
		// First relevant at offset 0 w.p. 2/3, at offset 1 w.p. 1/3.
		List<Candidate> group = List.of(c("a", 3, 0), c("b", 2, 0), c("c", 0, 0));
		assertThat(RankingMetrics.reciprocalRank(group, 2)).isCloseTo(2.0 / 3 + 1.0 / 3 / 2, within(1e-12));
		assertThat(RankingMetrics.reciprocalRank(List.of(c("x", 1, 5)), 2)).isZero();
	}

	@Test
	void setCountsGivePrecisionRecallAndF1() {
		SetCounts counts = RankingMetrics.compare(Set.of("java", "docker", "rest"), Set.of("java", "docker", "aws", "git"));
		assertThat(counts).isEqualTo(new SetCounts(2, 1, 2));
		assertThat(counts.precision()).isCloseTo(2.0 / 3, within(1e-12));
		assertThat(counts.recall()).isCloseTo(0.5, within(1e-12));
		assertThat(counts.f1()).isCloseTo(2 * (2.0 / 3) * 0.5 / (2.0 / 3 + 0.5), within(1e-12));
		assertThat(new SetCounts(0, 0, 0).f1()).isZero();
	}

}
