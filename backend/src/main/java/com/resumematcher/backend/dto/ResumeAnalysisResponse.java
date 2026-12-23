package com.resumematcher.backend.dto;

import java.util.List;

/**
 * AI-generated, so never authoritative.
 *
 * @param notice a short note about how the analysis was produced (e.g. input
 *               that had to be shortened), or null
 */
public record ResumeAnalysisResponse(
		List<String> strengths,
		List<String> gaps,
		List<String> suggestions,
		String notice
) {

	public ResumeAnalysisResponse(List<String> strengths, List<String> gaps, List<String> suggestions) {
		this(strengths, gaps, suggestions, null);
	}

}
