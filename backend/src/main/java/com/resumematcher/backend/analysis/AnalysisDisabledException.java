package com.resumematcher.backend.analysis;

/**
 * AI analysis is switched off in this deployment ({@code analysis.enabled=false}),
 * as opposed to enabled but failing. Still a 503, but with its own message so
 * users aren't told to retry something that won't start working on its own.
 */
public class AnalysisDisabledException extends AnalysisUnavailableException {

	public AnalysisDisabledException() {
		super("AI analysis is not enabled");
	}

}
