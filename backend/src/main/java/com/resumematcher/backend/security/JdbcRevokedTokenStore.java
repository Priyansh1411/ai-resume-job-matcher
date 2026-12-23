package com.resumematcher.backend.security;

import java.sql.Timestamp;
import java.time.Instant;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * MySQL-backed {@link RevokedTokenStore} over the {@code revoked_tokens} table
 * (V6 migration). Plain JDBC rather than a JPA entity: each operation is one
 * statement whose exact SQL matters - the insert's duplicate-key handling is
 * what makes revocation atomic and idempotent - and nothing here benefits
 * from entity state tracking.
 *
 * <p>Timestamps are bound as {@link Timestamp} from {@link Instant}s computed
 * in Java, and every comparison uses a Java-supplied "now", so stored values
 * and comparisons always go through the same driver conversion
 * (serverTimezone=UTC in the datasource URL).
 */
@Repository
public class JdbcRevokedTokenStore implements RevokedTokenStore {

	// ON DUPLICATE KEY UPDATE with a no-op assignment rather than INSERT IGNORE:
	// IGNORE would also silently swallow unrelated errors (e.g. a value that
	// doesn't fit a column) and turn them into a "successful" logout.
	private static final String REVOKE_SQL = """
			INSERT INTO revoked_tokens (issuer, token_id, user_id, expires_at, revoked_at)
			VALUES (?, ?, ?, ?, ?)
			ON DUPLICATE KEY UPDATE token_id = token_id
			""";

	private static final String IS_REVOKED_SQL = """
			SELECT COUNT(*) FROM revoked_tokens
			WHERE issuer = ? AND token_id = ? AND expires_at > ?
			""";

	private static final String DELETE_EXPIRED_SQL = """
			DELETE FROM revoked_tokens
			WHERE expires_at <= ?
			ORDER BY expires_at
			LIMIT ?
			""";

	private final JdbcTemplate jdbcTemplate;

	public JdbcRevokedTokenStore(JdbcTemplate jdbcTemplate) {
		this.jdbcTemplate = jdbcTemplate;
	}

	@Override
	public void revoke(String issuer, String tokenId, String userId, Instant expiresAt, Instant revokedAt) {
		jdbcTemplate.update(REVOKE_SQL, issuer, tokenId, userId, Timestamp.from(expiresAt), Timestamp.from(revokedAt));
	}

	@Override
	public boolean isRevoked(String issuer, String tokenId, Instant now) {
		Integer count = jdbcTemplate.queryForObject(IS_REVOKED_SQL, Integer.class, issuer, tokenId, Timestamp.from(now));
		return count != null && count > 0;
	}

	@Override
	public int deleteExpired(Instant now, int limit) {
		return jdbcTemplate.update(DELETE_EXPIRED_SQL, Timestamp.from(now), limit);
	}

}
