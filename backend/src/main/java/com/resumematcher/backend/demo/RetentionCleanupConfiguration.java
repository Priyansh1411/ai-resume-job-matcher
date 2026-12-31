package com.resumematcher.backend.demo;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.dao.DataAccessException;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.TransactionException;

/**
 * Runs the retention cleanup on a schedule while
 * {@code public-demo.cleanup.enabled} is true - by default exactly when the
 * public demo mode is on, so a deployment that has never been a demo runs
 * nothing. Its own scheduling switch, independent of the token revocation
 * cleanup's.
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
@ConditionalOnProperty(prefix = "public-demo.cleanup", name = "enabled", havingValue = "true")
public class RetentionCleanupConfiguration {

	@Bean
	public RetentionCleanupJob retentionCleanupJob(RetentionCleanupService retentionCleanupService) {
		return new RetentionCleanupJob(retentionCleanupService);
	}

	public static class RetentionCleanupJob {

		private static final Logger log = LoggerFactory.getLogger(RetentionCleanupJob.class);

		private final RetentionCleanupService retentionCleanupService;

		RetentionCleanupJob(RetentionCleanupService retentionCleanupService) {
			this.retentionCleanupService = retentionCleanupService;
		}

		@Scheduled(initialDelayString = "${public-demo.cleanup.initial-delay:PT1M}",
				fixedDelayString = "${public-demo.cleanup.interval:PT15M}")
		public void run() {
			try {
				retentionCleanupService.runOnce();
			} catch (DataAccessException | TransactionException e) {
				// Expired accounts are refused at sign-in and on every request
				// regardless; the next run deletes them. No stack trace or SQL.
				log.warn("Retention cleanup failed ({}); will retry on the next run", e.getClass().getSimpleName());
			}
		}

	}

}
