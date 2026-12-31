package com.resumematcher.backend.service;

/** Every parsing permit stayed busy for the whole queue timeout; answered 503. */
public class ParsingCapacityExceededException extends RuntimeException {

	private final long retryAfterSeconds;

	public ParsingCapacityExceededException(long retryAfterSeconds) {
		super("The server is busy processing other documents. Please try again in a few seconds.", null, false, false);
		this.retryAfterSeconds = retryAfterSeconds;
	}

	public long retryAfterSeconds() {
		return retryAfterSeconds;
	}

}
