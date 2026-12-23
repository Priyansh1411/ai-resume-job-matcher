package com.resumematcher.backend.dto;

import java.util.Set;

/**
 * @param matchingMode KEYWORD, SEMANTIC or KEYWORD_FALLBACK - the path that
 *                     actually produced this result
 * @param notice       a short note about how the result was produced, or null
 */
public record ResumeMatchResponse(
		int matchScorePercentage,
		Set<String> matchedSkills,
		Set<String> missingSkills,
		Set<String> matchedRequiredSkills,
		Set<String> missingRequiredSkills,
		Set<String> matchedPreferredSkills,
		Set<String> missingPreferredSkills,
		String matchingMode,
		String notice
) {
}
