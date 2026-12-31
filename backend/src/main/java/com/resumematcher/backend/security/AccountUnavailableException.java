package com.resumematcher.backend.security;

/**
 * The authenticated account no longer exists (it was deleted, or it expired)
 * at the moment a write on its behalf was about to happen - after the request
 * itself passed authentication. Answered like any unauthenticated request:
 * 401, with the usual message. Thrown only by an explicit check of the
 * account under a lock (see {@code ResumeUploadWriter}), never inferred from
 * a database error, so an unrelated failure is never reported as 401.
 */
public class AccountUnavailableException extends RuntimeException {

	public AccountUnavailableException() {
		super("The account is no longer available", null, false, false);
	}

}
