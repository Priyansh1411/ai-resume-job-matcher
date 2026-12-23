package com.resumematcher.backend.matching.benchmark;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Ranking and set metrics for the matching benchmark. The matcher's integer
 * scores tie often (most unrelated candidates score 0), so every ranking
 * metric here is tie-aware: candidates with equal scores are treated as being
 * in random order and the metric is its expected value over those orders -
 * never an arbitrary tie-break that could flatter or penalize the matcher.
 */
final class RankingMetrics {

	/** A candidate for one job: its graded label and the score under test. */
	record Candidate(String resumeId, int relevance, int score) {
	}

	/** Micro-averaged set agreement counts. */
	record SetCounts(int truePositives, int falsePositives, int falseNegatives) {

		SetCounts plus(SetCounts other) {
			return new SetCounts(truePositives + other.truePositives, falsePositives + other.falsePositives,
					falseNegatives + other.falseNegatives);
		}

		double precision() {
			int predicted = truePositives + falsePositives;
			return predicted == 0 ? 0 : (double) truePositives / predicted;
		}

		double recall() {
			int actual = truePositives + falseNegatives;
			return actual == 0 ? 0 : (double) truePositives / actual;
		}

		double f1() {
			double p = precision();
			double r = recall();
			return p + r == 0 ? 0 : 2 * p * r / (p + r);
		}

	}

	private RankingMetrics() {
	}

	static SetCounts compare(java.util.Set<String> predicted, java.util.Set<String> actual) {
		int tp = (int) predicted.stream().filter(actual::contains).count();
		return new SetCounts(tp, predicted.size() - tp, actual.size() - tp);
	}

	/** Groups of equal score, best score first. */
	static List<List<Candidate>> tieGroups(List<Candidate> candidates) {
		List<Candidate> sorted = new ArrayList<>(candidates);
		sorted.sort(Comparator.comparingInt(Candidate::score).reversed());
		List<List<Candidate>> groups = new ArrayList<>();
		for (Candidate candidate : sorted) {
			if (groups.isEmpty() || groups.getLast().getFirst().score() != candidate.score()) {
				groups.add(new ArrayList<>());
			}
			groups.getLast().add(candidate);
		}
		return groups;
	}

	static double gain(int relevance) {
		return StrictMath.pow(2, relevance) - 1;
	}

	static double discount(int rank) {
		return 1 / (StrictMath.log(rank + 1) / StrictMath.log(2));
	}

	/**
	 * NDCG@k with exponential gain (2^rel - 1), tie-aware (McSherry and Najork,
	 * ECIR 2008): every member of a tie group spanning ranks p..q gets the mean
	 * discount of those ranks, counting ranks beyond k as 0.
	 */
	static double ndcgAt(List<Candidate> candidates, int k) {
		double dcg = 0;
		int position = 1;
		for (List<Candidate> group : tieGroups(candidates)) {
			double discountSum = 0;
			for (int rank = position; rank < position + group.size(); rank++) {
				discountSum += rank <= k ? discount(rank) : 0;
			}
			double meanDiscount = discountSum / group.size();
			for (Candidate candidate : group) {
				dcg += gain(candidate.relevance()) * meanDiscount;
			}
			position += group.size();
		}
		List<Integer> ideal = candidates.stream().map(Candidate::relevance).sorted(Comparator.reverseOrder()).toList();
		double idealDcg = 0;
		for (int i = 0; i < Math.min(k, ideal.size()); i++) {
			idealDcg += gain(ideal.get(i)) * discount(i + 1);
		}
		return idealDcg == 0 ? 0 : dcg / idealDcg;
	}

	/**
	 * Expected reciprocal rank of the first candidate with relevance >=
	 * {@code threshold}. In the first tie group containing any (n members, m
	 * of them relevant, starting at rank p), the first relevant one lands at
	 * rank p + t with probability C(n-1-t, m-1) / C(n, m).
	 */
	static double reciprocalRank(List<Candidate> candidates, int threshold) {
		int position = 1;
		for (List<Candidate> group : tieGroups(candidates)) {
			int n = group.size();
			int m = (int) group.stream().filter(c -> c.relevance() >= threshold).count();
			if (m > 0) {
				double total = binomial(n, m);
				double expected = 0;
				for (int t = 0; t <= n - m; t++) {
					expected += binomial(n - 1 - t, m - 1) / total / (position + t);
				}
				return expected;
			}
			position += n;
		}
		return 0;
	}

	/**
	 * Pairs of candidates with different labels, and how many of them the
	 * scores order correctly: a strictly correct order counts 1, a tied score
	 * 1/2, a reversed order 0. Returned as {correct, total} for micro-averaging.
	 */
	static double[] pairwiseOrdering(List<Candidate> candidates) {
		double correct = 0;
		int total = 0;
		for (int i = 0; i < candidates.size(); i++) {
			for (int j = i + 1; j < candidates.size(); j++) {
				Candidate a = candidates.get(i);
				Candidate b = candidates.get(j);
				if (a.relevance() == b.relevance()) {
					continue;
				}
				Candidate better = a.relevance() > b.relevance() ? a : b;
				Candidate worse = better == a ? b : a;
				total++;
				correct += better.score() > worse.score() ? 1 : better.score() == worse.score() ? 0.5 : 0;
			}
		}
		return new double[] {correct, total};
	}

	static double binomial(int n, int k) {
		if (k < 0 || k > n) {
			return 0;
		}
		double result = 1;
		for (int i = 1; i <= k; i++) {
			result = result * (n - k + i) / i;
		}
		return result;
	}

}
