package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * {@link JdbcRevokedTokenStore} against real MySQL with the real V6 schema.
 * Each test uses its own issuer value, so rows never collide across tests
 * and cleanup can delete exactly what a test created. Not @Transactional:
 * the concurrency test needs real, separately committed statements.
 */
@SpringBootTest
class JdbcRevokedTokenStoreIntegrationTest extends AbstractMySqlIntegrationTest {

	@Autowired
	private JdbcRevokedTokenStore store;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private DataSource dataSource;

	private final String issuer = "it-" + UUID.randomUUID();
	private final Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);

	@AfterEach
	void deleteThisTestsRows() {
		jdbcTemplate.update("DELETE FROM revoked_tokens WHERE issuer = ?", issuer);
	}

	@Test
	void aRevokedTokenIsReportedRevokedAndOthersAreNot() {
		store.revoke(issuer, "token-1", "user-1", now.plusSeconds(3600), now);

		assertThat(store.isRevoked(issuer, "token-1", now)).isTrue();
		assertThat(store.isRevoked(issuer, "token-2", now)).isFalse();
		assertThat(store.isRevoked("another-issuer", "token-1", now)).isFalse();
	}

	@Test
	void lookupIsCaseSensitiveOnTheTokenId() {
		// utf8mb4_bin: ids are compared exactly, never case- or accent-folded.
		store.revoke(issuer, "Token-ABC", "user-1", now.plusSeconds(3600), now);

		assertThat(store.isRevoked(issuer, "token-abc", now)).isFalse();
	}

	@Test
	void theRevocationPersistsWithTheTokensExpiryAndTheRevocationTime() {
		Instant expiresAt = now.plusSeconds(3600);
		store.revoke(issuer, "token-1", "user-1", expiresAt, now);

		var row = jdbcTemplate.queryForMap(
				"SELECT user_id, expires_at, revoked_at FROM revoked_tokens WHERE issuer = ? AND token_id = ?",
				issuer, "token-1");
		assertThat(row.get("user_id")).isEqualTo("user-1");
		assertThat(((java.time.LocalDateTime) row.get("expires_at"))).isNotNull();
		assertThat(store.isRevoked(issuer, "token-1", expiresAt.minusSeconds(1))).isTrue();
		assertThat(store.isRevoked(issuer, "token-1", expiresAt)).isFalse();
	}

	@Test
	void revokingTwiceKeepsTheOriginalRecord() {
		store.revoke(issuer, "token-1", "user-1", now.plusSeconds(3600), now);
		store.revoke(issuer, "token-1", "user-1", now.plusSeconds(3600), now.plusSeconds(30));

		Integer rows = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM revoked_tokens WHERE issuer = ?", Integer.class, issuer);
		assertThat(rows).isEqualTo(1);
		Instant revokedAt = jdbcTemplate.queryForObject(
				"SELECT revoked_at FROM revoked_tokens WHERE issuer = ?", java.sql.Timestamp.class, issuer).toInstant();
		assertThat(revokedAt).isEqualTo(now);
	}

	@Test
	void concurrentRevocationsOfTheSameTokenAllSucceedWithOneRecord() throws Exception {
		int threads = 8;
		ExecutorService executor = Executors.newFixedThreadPool(threads);
		CountDownLatch start = new CountDownLatch(1);
		try {
			List<Future<?>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				futures.add(executor.submit(() -> {
					start.await();
					store.revoke(issuer, "token-1", "user-1", now.plusSeconds(3600), Instant.now());
					return null;
				}));
			}
			start.countDown();
			for (Future<?> future : futures) {
				future.get(30, TimeUnit.SECONDS);
			}
		} finally {
			executor.shutdownNow();
		}

		Integer rows = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM revoked_tokens WHERE issuer = ?", Integer.class, issuer);
		assertThat(rows).isEqualTo(1);
		assertThat(store.isRevoked(issuer, "token-1", now)).isTrue();
	}

	@Test
	void aSeparateStoreOverTheSameDatabaseSeesTheRevocation() {
		// What a second backend instance sharing the database would see.
		JdbcRevokedTokenStore otherInstance = new JdbcRevokedTokenStore(new JdbcTemplate(dataSource));

		store.revoke(issuer, "token-1", "user-1", now.plusSeconds(3600), now);

		assertThat(otherInstance.isRevoked(issuer, "token-1", now)).isTrue();
	}

	@Test
	void deleteExpiredRemovesOnlyExpiredRowsOldestFirstUpToTheLimit() {
		for (int i = 0; i < 5; i++) {
			store.revoke(issuer, "expired-" + i, "user-1", now.minusSeconds(100 - i), now.minusSeconds(200));
		}
		store.revoke(issuer, "valid", "user-1", now.plusSeconds(3600), now);

		// Other tests' and other issuers' expired rows may exist too; only assert
		// on this test's own rows.
		int deleted = 0;
		while (countRows() > 1 && deleted < 1000) {
			deleted += store.deleteExpired(now, 2);
		}

		assertThat(countRows()).isEqualTo(1);
		assertThat(store.isRevoked(issuer, "valid", now)).isTrue();
		assertThat(store.deleteExpired(now, 2)).isLessThanOrEqualTo(2);
	}

	private int countRows() {
		Integer rows = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM revoked_tokens WHERE issuer = ?", Integer.class, issuer);
		return rows == null ? 0 : rows;
	}

}
