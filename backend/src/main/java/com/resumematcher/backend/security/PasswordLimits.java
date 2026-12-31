package com.resumematcher.backend.security;

import java.nio.charset.StandardCharsets;

/**
 * BCrypt's input limit, applied the same way wherever a password is accepted.
 *
 * <p>BCrypt reads at most 72 bytes. Spring Security's encoder refuses to hash
 * anything longer (it has done so in every version this project has used), so
 * no stored account has a longer password - registration also rejects one
 * up front. Its {@code matches()}, however, compares only the first 72 bytes,
 * so without this check a longer value that merely starts with the password
 * would be accepted at login or account deletion.
 */
public final class PasswordLimits {

	public static final int MAX_PASSWORD_BYTES = 72;

	private PasswordLimits() {
	}

	public static boolean exceedsMaximumLength(String password) {
		return password != null && password.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES;
	}

}
