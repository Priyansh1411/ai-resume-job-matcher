package com.resumematcher.backend.security;

/**
 * Whether the account a token was issued to still exists and has not
 * expired. Checked by {@link JwtAuthenticationFilter} on every request that
 * carries a valid, unrevoked token, so deleting an account - or its expiry in
 * the public demo - ends every session it had at once, not only the one that
 * asked for the deletion.
 *
 * Account ids are random UUIDs and are never reused, so a token issued to a
 * deleted account can never match an account created later.
 */
@FunctionalInterface
public interface AccountExistenceCheck {

	/**
	 * @throws AccountStatusUnavailableException if it could not be determined
	 */
	boolean isActive(String userId);

}
