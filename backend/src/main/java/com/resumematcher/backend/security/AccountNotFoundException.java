package com.resumematcher.backend.security;

/**
 * The authenticated token's account no longer exists. Normally the JWT filter
 * already rejects such a token; this covers a request that passed the filter
 * just before a concurrent deletion of the same account committed.
 */
public class AccountNotFoundException extends RuntimeException {

	public AccountNotFoundException(String message) {
		super(message);
	}

}
