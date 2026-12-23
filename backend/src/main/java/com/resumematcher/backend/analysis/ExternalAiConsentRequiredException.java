package com.resumematcher.backend.analysis;

/** AI analysis was requested without the user's consent to external processing. */
public class ExternalAiConsentRequiredException extends RuntimeException {

	public ExternalAiConsentRequiredException() {
		super("External AI processing was not confirmed");
	}

}
