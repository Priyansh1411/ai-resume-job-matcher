package com.resumematcher.backend.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.UUID;

import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/**
 * The scheduled run, in a context of its own that is closed afterwards: with
 * the public demo on, the cleanup runs by itself and deletes an expired
 * account within a few intervals.
 */
@SpringBootTest
@TestPropertySource(properties = {
		"public-demo.enabled=true",
		"public-demo.cleanup.enabled=true",
		"public-demo.cleanup.initial-delay=PT0.2S",
		"public-demo.cleanup.interval=PT0.3S"})
@DirtiesContext
class RetentionCleanupScheduleIntegrationTest extends AbstractMySqlIntegrationTest {

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private ApplicationContext applicationContext;

	@Test
	void runsOnItsOwnAndDeletesAnExpiredAccount() throws Exception {
		assertThat(applicationContext.getBeansOfType(RetentionCleanupConfiguration.RetentionCleanupJob.class)).hasSize(1);
		String expired = insertUser(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1));
		String active = insertUser(LocalDateTime.now(ZoneOffset.UTC).plusDays(7));

		long deadline = System.nanoTime() + 20_000_000_000L;
		while (count(expired) > 0 && System.nanoTime() < deadline) {
			Thread.sleep(100);
		}

		assertThat(count(expired)).as("deleted by the scheduled run").isZero();
		assertThat(count(active)).isEqualTo(1);
		jdbcTemplate.update("DELETE FROM users WHERE id = ?", active);
	}

	private String insertUser(LocalDateTime expiresAt) {
		String userId = UUID.randomUUID().toString();
		jdbcTemplate.update("INSERT INTO users (id, email, password_hash, expires_at) VALUES (?, ?, 'hash', ?)", userId,
				"schedule-" + userId + "@example.test", expiresAt);
		return userId;
	}

	private int count(String userId) {
		Integer value = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE id = ?", Integer.class, userId);
		return value == null ? 0 : value;
	}

}
