package com.resumematcher.backend.security;

import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.dao.DataAccessResourceFailureException;

/**
 * Test-only {@link RevokedTokenStore} with the same contract as
 * {@link JdbcRevokedTokenStore} (idempotent revoke, expiry-aware lookup,
 * bounded oldest-first deletion), so unit tests of the revocation logic don't
 * need a database. {@link #failWith} simulates the store being unreachable.
 * The real store's behaviour is covered against MySQL by
 * JdbcRevokedTokenStoreIntegrationTest.
 */
class InMemoryRevokedTokenStore implements RevokedTokenStore {

	private record Key(String issuer, String tokenId) {
	}

	private final Map<Key, Instant> expiries = new ConcurrentHashMap<>();
	private volatile DataAccessResourceFailureException failure;

	static TokenRevocationService service(InMemoryRevokedTokenStore store) {
		return new TokenRevocationService(store, Clock.systemUTC(), 1000, 20);
	}

	void failWith(DataAccessResourceFailureException failure) {
		this.failure = failure;
	}

	int size() {
		return expiries.size();
	}

	@Override
	public void revoke(String issuer, String tokenId, String userId, Instant expiresAt, Instant revokedAt) {
		throwIfFailing();
		expiries.putIfAbsent(new Key(issuer, tokenId), expiresAt);
	}

	@Override
	public boolean isRevoked(String issuer, String tokenId, Instant now) {
		throwIfFailing();
		Instant expiresAt = expiries.get(new Key(issuer, tokenId));
		return expiresAt != null && expiresAt.isAfter(now);
	}

	@Override
	public int deleteExpired(Instant now, int limit) {
		throwIfFailing();
		int[] deleted = {0};
		expiries.entrySet().stream()
				.filter(entry -> !entry.getValue().isAfter(now))
				.sorted(Map.Entry.comparingByValue())
				.limit(limit)
				.toList()
				.forEach(entry -> {
					expiries.remove(entry.getKey());
					deleted[0]++;
				});
		return deleted[0];
	}

	private void throwIfFailing() {
		if (failure != null) {
			throw failure;
		}
	}

}
