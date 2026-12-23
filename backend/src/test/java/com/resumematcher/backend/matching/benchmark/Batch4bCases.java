package com.resumematcher.backend.matching.benchmark;

import java.util.List;
import java.util.Set;

import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.matching.MatchResult;

/** The ten Batch 4B analysis cases, for offline tools outside this package. */
public final class Batch4bCases {

	public record Case(String id, String kind, String resumeText, String jobText) {
	}

	private Batch4bCases() {
	}

	public static List<Case> cases() {
		return LiveAnalysisEvaluator.cases(BenchmarkDataset.load()).stream()
				.map(c -> new Case(c.id(), c.kind(), c.resumeText(), c.jobText())).toList();
	}

	/** The deterministic check the evaluator sends with each case (keyword v2). */
	public static MatchResult check(Case c) {
		return AnalysisTestSupport.keywordMatcher("v2").match(Set.of(), c.resumeText(), c.jobText());
	}

}
