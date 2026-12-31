package com.resumematcher.backend.extraction;

/**
 * The document will not be processed at all: its content isn't of the type it
 * claims, it is password-protected, or it exceeds a resource limit. Unlike a
 * {@link TextExtractionException} (a document of the right kind that simply
 * yields no text, recorded as FAILED), nothing is stored for it.
 *
 * <p>The message is shown to the user, so it is always one of the fixed
 * strings in {@link ExtractionLimits} - never a parser's own message, which
 * could quote the document.
 */
public class DocumentRejectedException extends RuntimeException {

	private final String reason;

	public DocumentRejectedException(String reason, String message) {
		super(message, null, false, false);
		this.reason = reason;
	}

	/** A fixed, low-cardinality tag for metrics. */
	public String reason() {
		return reason;
	}

}
