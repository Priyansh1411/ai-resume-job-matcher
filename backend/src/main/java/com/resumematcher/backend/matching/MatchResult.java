package com.resumematcher.backend.matching;

import java.util.List;
import java.util.Set;

/**
 * @param mode    which scoring path produced this result
 * @param notice  a short user-facing note about how it was produced (e.g. a
 *                fallback, or input that had to be shortened), or null
 */
public record MatchResult(
		int matchScorePercentage,
		Set<String> matchedSkills,
		Set<String> missingSkills,
		Set<String> matchedRequiredSkills,
		Set<String> missingRequiredSkills,
		Set<String> matchedPreferredSkills,
		Set<String> missingPreferredSkills,
		MatchingMode mode,
		String notice,
		String scoringVersion,
		List<RequirementEvidence> requirements,
		Integer semanticSimilarityPercentage
) {

	/** Scoring version of the original keyword matcher. */
	public static final String KEYWORD_V1 = "keyword-v1";

	public MatchResult {
		requirements = requirements == null ? List.of() : List.copyOf(requirements);
	}

	/** A keyword (v1) result with no notice. */
	public MatchResult(int matchScorePercentage, Set<String> matchedSkills, Set<String> missingSkills,
			Set<String> matchedRequiredSkills, Set<String> missingRequiredSkills, Set<String> matchedPreferredSkills,
			Set<String> missingPreferredSkills) {
		this(matchScorePercentage, matchedSkills, missingSkills, matchedRequiredSkills, missingRequiredSkills,
				matchedPreferredSkills, missingPreferredSkills, MatchingMode.KEYWORD, null);
	}

	/** A v1 result in the given mode, with no requirement breakdown or semantic component. */
	public MatchResult(int matchScorePercentage, Set<String> matchedSkills, Set<String> missingSkills,
			Set<String> matchedRequiredSkills, Set<String> missingRequiredSkills, Set<String> matchedPreferredSkills,
			Set<String> missingPreferredSkills, MatchingMode mode, String notice) {
		this(matchScorePercentage, matchedSkills, missingSkills, matchedRequiredSkills, missingRequiredSkills,
				matchedPreferredSkills, missingPreferredSkills, mode, notice, KEYWORD_V1, List.of(), null);
	}

	public MatchResult withMode(MatchingMode newMode, String newNotice) {
		return new MatchResult(matchScorePercentage, matchedSkills, missingSkills, matchedRequiredSkills,
				missingRequiredSkills, matchedPreferredSkills, missingPreferredSkills, newMode, newNotice,
				scoringVersion, requirements, semanticSimilarityPercentage);
	}

	/**
	 * The same keyword result with an uncalibrated semantic similarity
	 * alongside it. The score itself is unchanged: similarity must not hide
	 * missing requirements.
	 */
	public MatchResult withSemanticSimilarity(int similarityPercentage, String newNotice) {
		return new MatchResult(matchScorePercentage, matchedSkills, missingSkills, matchedRequiredSkills,
				missingRequiredSkills, matchedPreferredSkills, missingPreferredSkills, MatchingMode.SEMANTIC,
				newNotice, scoringVersion, requirements, similarityPercentage);
	}

}
