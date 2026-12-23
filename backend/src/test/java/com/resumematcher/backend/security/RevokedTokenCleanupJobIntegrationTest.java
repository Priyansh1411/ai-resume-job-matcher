package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;

import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The scheduled cleanup actually runs and removes only expired revocation
 * records. The test profile disables the job everywhere else; it is switched
 * back on here with a short interval.
 */
@SpringBootTest(properties = {
		"jwt.revocation.cleanup.enabled=true",
		"jwt.revocation.cleanup.initial-delay=PT0S",
		"jwt.revocation.cleanup.interval=PT0.2S"
})
class RevokedTokenCleanupJobIntegrationTest extends AbstractMySqlIntegrationTest {

	@Autowired
	private JdbcTemplate jdbcTemplate;

	private final String issuer = "cleanup-it-" + UUID.randomUUID();

	@AfterEach
	void deleteThisTestsRows() {
		jdbcTemplate.update("DELETE FROM revoked_tokens WHERE issuer = ?", issuer);
	}

	@Test
	void theScheduledJobDeletesExpiredRecordsAndKeepsLiveOnes() throws Exception {
		Instant now = Instant.now();
		insert("expired", now.minusSeconds(60));
		insert("live", now.plusSeconds(3600));

		long deadline = System.currentTimeMillis() + 15_000;
		while (exists("expired") && System.currentTimeMillis() < deadline) {
			Thread.sleep(100);
		}

		assertThat(exists("expired")).isFalse();
		assertThat(exists("live")).isTrue();
	}

	private void insert(String tokenId, Instant expiresAt) {
		jdbcTemplate.update(
				"INSERT INTO revoked_tokens (issuer, token_id, user_id, expires_at, revoked_at) VALUES (?, ?, ?, ?, ?)",
				issuer, tokenId, "user-1", Timestamp.from(expiresAt), Timestamp.from(Instant.now()));
	}

	private boolean exists(String tokenId) {
		Integer rows = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM revoked_tokens WHERE issuer = ? AND token_id = ?", Integer.class, issuer, tokenId);
		return rows != null && rows > 0;
	}

}
