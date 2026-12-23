package com.resumematcher.backend.dto;

import java.util.List;
import java.util.Set;

import com.resumematcher.backend.matching.RequirementEvidence;

/**
 * @param matchingMode KEYWORD, SEMANTIC or KEYWORD_FALLBACK - the path that
 *                     actually produced this result
 * @param notice       a short note about how the result was produced, or null
 * @param scoringVersion keyword-v1 or keyword-v2: the rules that produced the score
 * @param requirements per-requirement evidence (keyword-v2 only; empty for v1)
 * @param semanticSimilarityPercentage cosine similarity of the two documents'
 *                     embeddings times 100, uncalibrated and informational;
 *                     null unless the semantic path produced this result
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
		String notice,
		String scoringVersion,
		List<RequirementEvidence> requirements,
		Integer semanticSimilarityPercentage
) {
}
