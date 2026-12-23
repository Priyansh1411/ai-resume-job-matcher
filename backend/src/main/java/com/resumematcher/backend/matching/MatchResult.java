package com.resumematcher.backend.matching;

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
		String notice
) {

	/** A keyword result with no notice. */
	public MatchResult(int matchScorePercentage, Set<String> matchedSkills, Set<String> missingSkills,
			Set<String> matchedRequiredSkills, Set<String> missingRequiredSkills, Set<String> matchedPreferredSkills,
			Set<String> missingPreferredSkills) {
		this(matchScorePercentage, matchedSkills, missingSkills, matchedRequiredSkills, missingRequiredSkills,
				matchedPreferredSkills, missingPreferredSkills, MatchingMode.KEYWORD, null);
	}

	public MatchResult withMode(MatchingMode newMode, String newNotice) {
		return new MatchResult(matchScorePercentage, matchedSkills, missingSkills, matchedRequiredSkills,
				missingRequiredSkills, matchedPreferredSkills, missingPreferredSkills, newMode, newNotice);
	}

}
