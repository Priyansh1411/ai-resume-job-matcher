package com.resumematcher.backend.dto;

/**
 * @param useExternalAi opt-in to semantic matching through the external AI
 *                      provider for this request; absent or false keeps it
 *                      keyword-only, with nothing sent off the server
 */
public record ResumeMatchRequest(
		@JobDescriptionText
		String jobDescription,
		Boolean useExternalAi
) {

	/** No external AI. */
	public ResumeMatchRequest(String jobDescription) {
		this(jobDescription, null);
	}

	public boolean externalAiRequested() {
		return Boolean.TRUE.equals(useExternalAi);
	}

}
