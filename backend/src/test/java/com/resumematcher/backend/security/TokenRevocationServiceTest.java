package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;

/**
 * The service's own logic, against {@link InMemoryRevokedTokenStore}. The
 * real MySQL-backed store - durability, idempotent inserts under concurrency,
 * bounded deletes - is covered by JdbcRevokedTokenStoreIntegrationTest.
 */
class TokenRevocationServiceTest {

	private static final String ISSUER = JwtService.DEFAULT_ISSUER;

	private final InMemoryRevokedTokenStore store = new InMemoryRevokedTokenStore();
	private final TokenRevocationService service = InMemoryRevokedTokenStore.service(store);

	@Test
	void aTokenThatWasNeverRevokedIsNotRevoked() {
		assertThat(service.isRevoked(claims("some-token-id", Instant.now().plusSeconds(60)))).isFalse();
	}

	@Test
	void aRevokedTokenIsRevoked() {
		JwtClaims claims = claims("token-1", Instant.now().plusSeconds(60));
		service.revoke(claims);

		assertThat(service.isRevoked(claims)).isTrue();
	}

	@Test
	void revokingOneTokenDoesNotAffectAnother() {
		service.revoke(claims("token-1", Instant.now().plusSeconds(60)));

		assertThat(service.isRevoked(claims("token-2", Instant.now().plusSeconds(60)))).isFalse();
	}

	@Test
	void aRevocationEntryPastItsExpiryNoLongerCountsAsRevoked() {
		JwtClaims claims = claims("token-1", Instant.now().minusSeconds(1));
		service.revoke(claims);

		// The token itself would already fail JwtService's own expiry check by this
		// point, so there's no security gap here - this just proves the revocation
		// entry doesn't linger and get treated as "still revoked" indefinitely.
		assertThat(service.isRevoked(claims)).isFalse();
	}

	@Test
	void revocationIsScopedByIssuer() {
		Instant expiresAt = Instant.now().plusSeconds(60);
		service.revoke(new JwtClaims("user-1", "shared-id", "issuer-a", expiresAt));

		assertThat(service.isRevoked(new JwtClaims("user-1", "shared-id", "issuer-a", expiresAt))).isTrue();
		assertThat(service.isRevoked(new JwtClaims("user-1", "shared-id", "issuer-b", expiresAt))).isFalse();
	}

	@Test
	void revokingTheSameTokenTwiceIsIdempotent() {
		JwtClaims claims = claims("token-1", Instant.now().plusSeconds(60));
		service.revoke(claims);
		service.revoke(claims);

		assertThat(service.isRevoked(claims)).isTrue();
		assertThat(store.size()).isEqualTo(1);
	}

	@Test
	void anUnreachableStoreFailsClosedOnLookup() {
		store.failWith(new DataAccessResourceFailureException("database unreachable"));

		assertThatThrownBy(() -> service.isRevoked(claims("token-1", Instant.now().plusSeconds(60))))
				.isInstanceOf(RevocationStatusUnavailableException.class)
				.hasCauseInstanceOf(DataAccessResourceFailureException.class);
	}

	@Test
	void anUnreachableStoreFailsLoudlyOnRevoke() {
		store.failWith(new DataAccessResourceFailureException("database unreachable"));

		assertThatThrownBy(() -> service.revoke(claims("token-1", Instant.now().plusSeconds(60))))
				.isInstanceOf(RevocationStatusUnavailableException.class);
	}

	@Test
	void purgeRemovesOnlyExpiredRecordsInBoundedBatches() {
		Instant now = Instant.parse("2026-12-23T12:00:00Z");
		TokenRevocationService boundedService =
				new TokenRevocationService(store, Clock.fixed(now, ZoneOffset.UTC), 2, 3);
		for (int i = 0; i < 9; i++) {
			boundedService.revoke(claims("expired-" + i, now.minusSeconds(60 + i)));
		}
		boundedService.revoke(claims("still-valid", now.plusSeconds(60)));

		// 2 per batch, at most 3 batches per run: 6 of the 9 expired go now...
		assertThat(boundedService.purgeExpired()).isEqualTo(6);
		assertThat(store.size()).isEqualTo(4);
		// ...the remaining 3 on the next run, which stops early once a batch
		// comes back short.
		assertThat(boundedService.purgeExpired()).isEqualTo(3);
		assertThat(boundedService.purgeExpired()).isZero();
		assertThat(boundedService.isRevoked(claims("still-valid", now.plusSeconds(60)))).isTrue();
	}

	private static JwtClaims claims(String tokenId, Instant expiresAt) {
		return new JwtClaims("user-1", tokenId, ISSUER, expiresAt);
	}

}
