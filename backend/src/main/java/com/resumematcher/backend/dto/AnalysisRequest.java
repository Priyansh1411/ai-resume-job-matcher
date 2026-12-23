package com.resumematcher.backend.dto;

/**
 * @param externalAiConsent the user confirmed, for this request, that their
 *                          resume text may be sent to the external AI provider
 */
public record AnalysisRequest(
		@JobDescriptionText
		String jobDescription,
		Boolean externalAiConsent
) {

	/** No external AI. */
	public AnalysisRequest(String jobDescription) {
		this(jobDescription, null);
	}

	public boolean consentGiven() {
		return Boolean.TRUE.equals(externalAiConsent);
	}

}
