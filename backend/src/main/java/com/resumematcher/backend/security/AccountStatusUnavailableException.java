package com.resumematcher.backend.security;

/**
 * Whether a token's account still exists could not be determined, because
 * the database failed. Callers must fail closed: a token whose account may
 * have been deleted is never treated as valid.
 */
public class AccountStatusUnavailableException extends RuntimeException {

	public AccountStatusUnavailableException(String message, Throwable cause) {
		super(message, cause);
	}

}
