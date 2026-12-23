package com.resumematcher.backend.security;

import java.time.Clock;
import java.time.Instant;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;

/**
 * Tracks logged-out tokens so {@link JwtAuthenticationFilter} can reject them
 * before their natural expiry, even though they'd otherwise still pass
 * signature/expiry validation.
 *
 * <p>Durable: revocations live in MySQL ({@link JdbcRevokedTokenStore}, the
 * {@code revoked_tokens} table), so they survive a backend restart, a MySQL
 * restart, and are seen by every backend instance sharing the database. (The
 * original in-memory version lost them all on restart - Batch 2 finding S2.)
 *
 * <p>Keyed by the token's verified {@code jti}, scoped by its issuer - see
 * {@link JwtClaims}. Never by the raw token or a hash of its serialized form:
 * only claims from a token whose signature already verified are ever looked
 * up, and any alternative encoding of the same signed claims carries the same
 * {@code jti}, so it can't slip past a revocation.
 *
 * <p>Fails closed: a storage failure surfaces as
 * {@link RevocationStatusUnavailableException}, never as "not revoked".
 */
@Service
public class TokenRevocationService {

	private final RevokedTokenStore store;
	private final Clock clock;
	private final int cleanupBatchSize;
	private final int cleanupMaxBatchesPerRun;

	@Autowired
	public TokenRevocationService(RevokedTokenStore store,
			@Value("${jwt.revocation.cleanup.batch-size:1000}") int cleanupBatchSize,
			@Value("${jwt.revocation.cleanup.max-batches-per-run:20}") int cleanupMaxBatchesPerRun) {
		this(store, Clock.systemUTC(), cleanupBatchSize, cleanupMaxBatchesPerRun);
	}

	public TokenRevocationService(RevokedTokenStore store, Clock clock, int cleanupBatchSize,
			int cleanupMaxBatchesPerRun) {
		if (cleanupBatchSize < 1 || cleanupMaxBatchesPerRun < 1) {
			throw new IllegalArgumentException("Cleanup batch size and batches per run must be positive");
		}
		this.store = store;
		this.clock = clock;
		this.cleanupBatchSize = cleanupBatchSize;
		this.cleanupMaxBatchesPerRun = cleanupMaxBatchesPerRun;
	}

	/**
	 * Revokes the token. Atomic and idempotent - revoking it again, even
	 * concurrently, succeeds without changing the original record.
	 *
	 * @throws RevocationStatusUnavailableException if the revocation could not be recorded
	 */
	public void revoke(JwtClaims claims) {
		try {
			store.revoke(claims.issuer(), claims.tokenId(), claims.userId(), claims.expiresAt(), clock.instant());
		} catch (DataAccessException e) {
			throw new RevocationStatusUnavailableException("Could not record the token revocation", e);
		}
	}

	/**
	 * @throws RevocationStatusUnavailableException if the status could not be determined
	 */
	public boolean isRevoked(JwtClaims claims) {
		try {
			return store.isRevoked(claims.issuer(), claims.tokenId(), clock.instant());
		} catch (DataAccessException e) {
			throw new RevocationStatusUnavailableException("Could not determine the token revocation status", e);
		}
	}

	/**
	 * Deletes revocation records whose token has expired anyway, in bounded
	 * batches: at most {@code batch-size} rows per statement and
	 * {@code max-batches-per-run} statements per call, so one run can never hold
	 * locks or run for long however large the backlog. Whatever is left is
	 * picked up by the next run; an expired token is rejected on its own
	 * regardless.
	 *
	 * @return how many records were deleted
	 */
	public int purgeExpired() {
		Instant now = clock.instant();
		int total = 0;
		for (int batch = 0; batch < cleanupMaxBatchesPerRun; batch++) {
			int deleted = store.deleteExpired(now, cleanupBatchSize);
			total += deleted;
			if (deleted < cleanupBatchSize) {
				break;
			}
		}
		return total;
	}

}
