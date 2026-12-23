package com.resumematcher.backend.security;

import java.time.Instant;

/**
 * Persistence for logged-out tokens, behind an interface so
 * {@link TokenRevocationService}'s own logic can be unit tested without a
 * database. The only production implementation is {@link JdbcRevokedTokenStore}.
 *
 * <p>Implementations signal a storage failure by throwing
 * {@link org.springframework.dao.DataAccessException}; callers must treat that
 * as "revocation status unknown", never as "not revoked".
 */
public interface RevokedTokenStore {

	/**
	 * Records the token as revoked. Idempotent and atomic: revoking an
	 * already-revoked token - including concurrently - succeeds and leaves the
	 * original record unchanged.
	 */
	void revoke(String issuer, String tokenId, String userId, Instant expiresAt, Instant revokedAt);

	/**
	 * Whether the token is revoked and its revocation still matters, i.e. the
	 * token itself has not yet expired as of {@code now}.
	 */
	boolean isRevoked(String issuer, String tokenId, Instant now);

	/**
	 * Deletes at most {@code limit} records whose token expired at or before
	 * {@code now}, oldest first, and returns how many were deleted.
	 */
	int deleteExpired(Instant now, int limit);

}
