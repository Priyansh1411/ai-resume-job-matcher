package com.resumematcher.backend.security;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;

/**
 * Periodically removes revocation records for tokens that have expired anyway
 * (see {@link TokenRevocationService#purgeExpired()} for the per-run bounds).
 * Switched off with {@code jwt.revocation.cleanup.enabled=false}, as the
 * test profile does so no background purge races a test. Each scheduled task
 * enables scheduling in its own configuration (the rate limiter's sweep and
 * the public demo's retention cleanup do too), so switching one off leaves
 * the others running.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "jwt.revocation.cleanup", name = "enabled", havingValue = "true", matchIfMissing = true)
public class RevokedTokenCleanupConfiguration {

	@Bean
	public RevokedTokenCleanupJob revokedTokenCleanupJob(TokenRevocationService tokenRevocationService) {
		return new RevokedTokenCleanupJob(tokenRevocationService);
	}

	public static class RevokedTokenCleanupJob {

		private static final Logger log = LoggerFactory.getLogger(RevokedTokenCleanupJob.class);

		private final TokenRevocationService tokenRevocationService;

		RevokedTokenCleanupJob(TokenRevocationService tokenRevocationService) {
			this.tokenRevocationService = tokenRevocationService;
		}

		@Scheduled(initialDelayString = "${jwt.revocation.cleanup.initial-delay:PT5M}",
				fixedDelayString = "${jwt.revocation.cleanup.interval:PT1H}")
		public void purgeExpiredRevocations() {
			try {
				int deleted = tokenRevocationService.purgeExpired();
				if (deleted > 0) {
					log.info("Removed {} expired token revocation record(s)", deleted);
				}
			} catch (DataAccessException e) {
				// Harmless to skip a run: expired tokens are rejected regardless, and
				// the next run catches up. Logged without the stack trace or SQL.
				log.warn("Expired token revocation cleanup failed ({}); will retry on the next run",
						e.getClass().getSimpleName());
			}
		}

	}

}
