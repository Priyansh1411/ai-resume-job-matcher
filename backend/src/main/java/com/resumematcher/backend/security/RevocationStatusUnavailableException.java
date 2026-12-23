package com.resumematcher.backend.security;

/**
 * Whether a token is revoked could not be determined - or a revocation could
 * not be recorded - because the revocation store failed. Callers must fail
 * closed: a token whose status is unknown is never treated as valid, and a
 * logout that could not be recorded is never reported as successful.
 */
public class RevocationStatusUnavailableException extends RuntimeException {

	public RevocationStatusUnavailableException(String message, Throwable cause) {
		super(message, cause);
	}

}
