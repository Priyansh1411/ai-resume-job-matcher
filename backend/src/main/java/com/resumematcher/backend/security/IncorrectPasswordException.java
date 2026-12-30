package com.resumematcher.backend.security;

/** The current password given to confirm a sensitive action was not the account's password. */
public class IncorrectPasswordException extends RuntimeException {

	public IncorrectPasswordException(String message) {
		super(message);
	}

}
