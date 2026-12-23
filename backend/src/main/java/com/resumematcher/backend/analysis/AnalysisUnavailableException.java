package com.resumematcher.backend.analysis;

/**
 * AI analysis could not be produced. The message is an internal diagnostic
 * (e.g. "Chat completion API returned status 429") for the server log only:
 * it is never sent to the client - see ResumeAnalysisController - and must
 * never contain the API key, the prompt, the resume or the provider's
 * response body.
 */
public class AnalysisUnavailableException extends RuntimeException {

	public AnalysisUnavailableException(String message) {
		super(message);
	}

	public AnalysisUnavailableException(String message, Throwable cause) {
		super(message, cause);
	}

}
