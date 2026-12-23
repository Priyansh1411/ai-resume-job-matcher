package com.resumematcher.backend.dto;

import java.util.List;

/**
 * AI-generated analysis of how a resume fits a job description, so never
 * authoritative. What the application checked and what it did not:
 *
 * <ul>
 * <li>{@code evidencedStrengths}: each one quotes the resume, and the quote was
 * checked to appear in the resume text the model was shown. Strengths that
 * named a skill the resume does not support were removed.</li>
 * <li>{@code missingRequirements}: computed deterministically by the
 * application, not by the model. Not evidenced is not proof the candidate
 * lacks the skill.</li>
 * <li>{@code summary}, {@code gaps}, {@code prioritizedSuggestions} and
 * {@code limitations}: model text, screened for instruction-like text,
 * hiring decisions, personal attributes, contradictions and suggestions to
 * claim unsupported skills, but not otherwise verified.</li>
 * <li>{@code removedItems}: what was removed and why (not the removed text).</li>
 * </ul>
 *
 * @param strengths      the points of {@code evidencedStrengths}, kept for
 *                       clients of the original response shape
 * @param suggestions    the texts of {@code prioritizedSuggestions}, in
 *                       priority order, kept for the same reason
 * @param notice         a short note about how the analysis was produced (e.g.
 *                       input that had to be shortened), or null
 * @param scoringVersion the keyword rules behind {@code missingRequirements}
 * @param generatedBy    who wrote the model text: {@code external-ai}
 */
public record ResumeAnalysisResponse(
		List<String> strengths,
		List<String> gaps,
		List<String> suggestions,
		String notice,
		String summary,
		List<EvidencedStrength> evidencedStrengths,
		List<PrioritizedSuggestion> prioritizedSuggestions,
		List<String> limitations,
		List<MissingRequirement> missingRequirements,
		List<RemovedItem> removedItems,
		String scoringVersion,
		String generatedBy
) {

	public static final String EXTERNAL_AI = "external-ai";

	/** @param evidence a verbatim quote of the resume text the model was shown */
	public record EvidencedStrength(String point, String evidence) {
	}

	/** @param priority 1 (most important) to 3 */
	public record PrioritizedSuggestion(int priority, String text) {
	}

	/**
	 * @param importance REQUIRED or PREFERRED
	 * @param reason     why it is not evidenced (NOT_MENTIONED, NEGATED,
	 *                   ASPIRATIONAL, THIRD_PARTY, INSTRUCTION_LIKE), or null
	 *                   when the keyword rules do not say
	 */
	public record MissingRequirement(String skill, String importance, String reason) {
	}

	/**
	 * @param section summary, strengths, gaps, suggestions or limitations
	 * @param reason  INSTRUCTION_LIKE, HIRING_DECISION, PERSONAL_ATTRIBUTE,
	 *                EVIDENCE_NOT_IN_RESUME, SKILL_NOT_SUPPORTED,
	 *                CONTRADICTS_RESUME or SUGGESTS_UNSUPPORTED_CLAIM
	 */
	public record RemovedItem(String section, String reason) {
	}

	public ResumeAnalysisResponse {
		strengths = copy(strengths);
		gaps = copy(gaps);
		suggestions = copy(suggestions);
		evidencedStrengths = copy(evidencedStrengths);
		prioritizedSuggestions = copy(prioritizedSuggestions);
		limitations = copy(limitations);
		missingRequirements = copy(missingRequirements);
		removedItems = copy(removedItems);
	}

	public ResumeAnalysisResponse(List<String> strengths, List<String> gaps, List<String> suggestions,
			String notice) {
		this(strengths, gaps, suggestions, notice, null, List.of(), List.of(), List.of(), List.of(), List.of(),
				null, EXTERNAL_AI);
	}

	public ResumeAnalysisResponse(List<String> strengths, List<String> gaps, List<String> suggestions) {
		this(strengths, gaps, suggestions, null);
	}

	private static <T> List<T> copy(List<T> list) {
		return list == null ? List.of() : List.copyOf(list);
	}

}
