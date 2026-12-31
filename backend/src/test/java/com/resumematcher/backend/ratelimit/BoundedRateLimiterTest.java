package com.resumematcher.backend.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import com.resumematcher.backend.observability.RateLimitMetrics;
import io.github.bucket4j.TimeMeter;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Memory bounds, expiry, saturation, concurrency and key minimisation of
 * {@link RateLimiterService} - with a manual clock, so time-dependent cases
 * are exact rather than timing-sensitive.
 */
class BoundedRateLimiterTest {

	/** A clock the test moves by hand; shared by the buckets and the store. */
	private static final class ManualTime implements TimeMeter {

		private final AtomicLong nanos = new AtomicLong(1_000_000_000_000L);

		@Override
		public long currentTimeNanos() {
			return nanos.get();
		}

		@Override
		public boolean isWallClockBased() {
			return false;
		}

		void advance(Duration duration) {
			nanos.addAndGet(duration.toNanos());
		}

	}

	private final ManualTime time = new ManualTime();
	private final SimpleMeterRegistry meterRegistry = new SimpleMeterRegistry();

	private RateLimiterService service(int requestsPerMinute, int maxTrackedClients) {
		return new RateLimiterService(true, requestsPerMinute, requestsPerMinute, requestsPerMinute,
				requestsPerMinute, requestsPerMinute, maxTrackedClients, time, new RateLimitMetrics(meterRegistry));
	}

	private static int allowed(RateLimiterService service, String key, RateLimitTier tier, int attempts) {
		int allowed = 0;
		for (int i = 0; i < attempts; i++) {
			if (service.tryConsume(key, tier).allowed()) {
				allowed++;
			}
		}
		return allowed;
	}

	@AfterEach
	void clearTransactionSynchronization() {
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.clearSynchronization();
		}
	}

	// ---------------------------------------------------------------- expiry

	@Test
	void anIdleEntryIsRemovedOnlyOnceItsBucketHasFullyRefilled() {
		RateLimiterService service = service(3, 100);
		assertThat(allowed(service, "ip:10.0.0.1", RateLimitTier.GENERAL, 3)).isEqualTo(3);

		time.advance(Duration.ofSeconds(40));
		service.sweepIdleClients();
		assertThat(service.trackedClients(RateLimitTier.GENERAL)).as("40 s idle: kept").isEqualTo(1);
		// Partly refilled (2 of 3 tokens after 40 s): the state was kept, not reset.
		assertThat(allowed(service, "ip:10.0.0.1", RateLimitTier.GENERAL, 3)).isEqualTo(2);

		time.advance(RateLimiterService.IDLE_EXPIRY.minusNanos(1));
		service.sweepIdleClients();
		assertThat(service.trackedClients(RateLimitTier.GENERAL)).as("just under the expiry: kept").isEqualTo(1);

		time.advance(Duration.ofNanos(1));
		service.sweepIdleClients();
		assertThat(service.trackedClients(RateLimitTier.GENERAL)).as("at the expiry: removed").isZero();
		assertThat(allowed(service, "ip:10.0.0.1", RateLimitTier.GENERAL, 4))
				.as("a returning client gets exactly the full budget it would have had anyway")
				.isEqualTo(3);
	}

	@Test
	void expiryIsLosslessBecauseAnEntryIdleForTheExpiryPeriodIsAlwaysFull() {
		// Keep one entry alive and one idle; compare an evicted client with one
		// that was never evicted (on a service with no eviction pressure).
		RateLimiterService evicting = service(5, 100);
		RateLimiterService reference = service(5, 100);
		for (RateLimiterService s : List.of(evicting, reference)) {
			assertThat(allowed(s, "user:a", RateLimitTier.GENERAL, 5)).isEqualTo(5);
		}
		time.advance(RateLimiterService.IDLE_EXPIRY);
		evicting.sweepIdleClients();
		assertThat(evicting.trackedClients(RateLimitTier.GENERAL)).isZero();
		assertThat(reference.trackedClients(RateLimitTier.GENERAL)).isEqualTo(1);

		assertThat(allowed(evicting, "user:a", RateLimitTier.GENERAL, 10))
				.isEqualTo(allowed(reference, "user:a", RateLimitTier.GENERAL, 10))
				.isEqualTo(5);
	}

	// ---------------------------------------------------------------- capacity and saturation

	@Test
	void aFullTierMakesNewClientsShareOneStrictBudgetWhileTrackedClientsAreUnaffected() {
		RateLimiterService service = service(2, 3);
		for (String key : List.of("ip:a", "ip:b", "ip:c")) {
			assertThat(allowed(service, key, RateLimitTier.AUTH_LOGIN, 1)).isEqualTo(1);
		}
		assertThat(service.trackedClients(RateLimitTier.AUTH_LOGIN)).isEqualTo(3);

		// Three more clients: together they get one client's budget (2), not 6.
		int sharedAllowed = 0;
		for (String key : List.of("ip:d", "ip:e", "ip:f")) {
			sharedAllowed += allowed(service, key, RateLimitTier.AUTH_LOGIN, 2);
		}
		assertThat(sharedAllowed).isEqualTo(2);
		assertThat(service.trackedClients(RateLimitTier.AUTH_LOGIN)).isEqualTo(3);
		assertThat(meterRegistry.get("rate_limit.overflow").tag("tier", "auth_login").counter().count())
				.isEqualTo(6.0);

		// A tracked client still has its own remaining token.
		assertThat(allowed(service, "ip:a", RateLimitTier.AUTH_LOGIN, 2)).isEqualTo(1);
	}

	@Test
	void aFullTierFreesRoomForNewClientsOnceOldEntriesExpireEvenWithoutTheScheduledSweep() {
		RateLimiterService service = service(2, 2);
		allowed(service, "ip:a", RateLimitTier.GENERAL, 1);
		allowed(service, "ip:b", RateLimitTier.GENERAL, 1);

		time.advance(RateLimiterService.IDLE_EXPIRY);
		// No sweepIdleClients() call: the request finding the tier full sweeps.
		assertThat(allowed(service, "ip:c", RateLimitTier.GENERAL, 3)).isEqualTo(2);
		assertThat(service.trackedClients(RateLimitTier.GENERAL)).isEqualTo(1);
	}

	@Test
	void aFloodOfDistinctKeysNeverGrowsATierPastItsLimitOrPastItsTotalBudget() {
		int max = 1_000;
		int perMinute = 3;
		RateLimiterService service = service(perMinute, max);
		int allowed = 0;
		for (int i = 0; i < 100_000; i++) {
			if (service.tryConsume("ip:198.51." + (i / 256) + "." + (i % 256), RateLimitTier.AUTH_REGISTER)
					.allowed()) {
				allowed++;
			}
			assertThat(service.trackedClients(RateLimitTier.AUTH_REGISTER)).isLessThanOrEqualTo(max);
		}
		// Each key sends once: the first `max` get their own bucket, everyone
		// else shares the overflow budget of `perMinute`.
		assertThat(allowed).isEqualTo(max + perMinute);
		assertThat(service.trackedClients(RateLimitTier.AUTH_REGISTER)).isEqualTo(max);
		assertThat(meterRegistry.get("rate_limit.tracked_clients").tag("tier", "auth_register").gauge().value())
				.isEqualTo(max);
	}

	@Test
	void theDefaultLimitIsTenThousandClientsPerTier() {
		RateLimiterService service = new RateLimiterService(true, 1, 1, 1, 1, 1, new RateLimitMetrics(meterRegistry));
		for (int i = 0; i < 10_050; i++) {
			service.tryConsume("ip:" + i, RateLimitTier.GENERAL);
		}
		assertThat(service.trackedClients(RateLimitTier.GENERAL))
				.isEqualTo(RateLimiterService.DEFAULT_MAX_TRACKED_CLIENTS_PER_TIER)
				.isEqualTo(10_000);
	}

	// ---------------------------------------------------------------- concurrency

	@Test
	void concurrentRequestsForOneClientNeverExceedItsBudgetEvenWhileSweepsRun() throws Exception {
		int perMinute = 50;
		RateLimiterService service = service(perMinute, 10);
		AtomicInteger allowed = new AtomicInteger();
		AtomicBoolean done = new AtomicBoolean();
		ExecutorService pool = Executors.newFixedThreadPool(17);
		try {
			CountDownLatch start = new CountDownLatch(1);
			Future<?> sweeper = pool.submit(() -> {
				await(start);
				while (!done.get()) {
					service.sweepIdleClients();
				}
			});
			List<Future<?>> clients = new ArrayList<>();
			for (int t = 0; t < 16; t++) {
				clients.add(pool.submit(() -> {
					await(start);
					for (int i = 0; i < 100; i++) {
						if (service.tryConsume("user:shared", RateLimitTier.GENERAL).allowed()) {
							allowed.incrementAndGet();
						}
					}
				}));
			}
			start.countDown();
			for (Future<?> client : clients) {
				client.get(30, TimeUnit.SECONDS);
			}
			done.set(true);
			sweeper.get(30, TimeUnit.SECONDS);
		} finally {
			pool.shutdownNow();
		}
		assertThat(allowed.get()).isEqualTo(perMinute);
	}

	@Test
	void concurrentRemovalOfIdleEntriesNeverLetsAClientPastItsBudget() throws Exception {
		// The race the per-key compute calls close: a request consuming from an
		// entry at the very moment a sweep decides to remove it. The entry has
		// just become removable (idle exactly the expiry), so whichever happens
		// first, the client ends with exactly one full budget.
		int perMinute = 20;
		for (int round = 0; round < 50; round++) {
			RateLimiterService service = service(perMinute, 10);
			allowed(service, "user:race", RateLimitTier.GENERAL, perMinute);
			time.advance(RateLimiterService.IDLE_EXPIRY);
			AtomicInteger allowed = new AtomicInteger();
			ExecutorService pool = Executors.newFixedThreadPool(9);
			try {
				CountDownLatch start = new CountDownLatch(1);
				List<Future<?>> futures = new ArrayList<>();
				futures.add(pool.submit(() -> {
					await(start);
					service.sweepIdleClients();
				}));
				for (int t = 0; t < 8; t++) {
					futures.add(pool.submit(() -> {
						await(start);
						for (int i = 0; i < 10; i++) {
							if (service.tryConsume("user:race", RateLimitTier.GENERAL).allowed()) {
								allowed.incrementAndGet();
							}
						}
					}));
				}
				start.countDown();
				for (Future<?> future : futures) {
					future.get(30, TimeUnit.SECONDS);
				}
			} finally {
				pool.shutdownNow();
			}
			assertThat(allowed.get()).as("round " + round).isEqualTo(perMinute);
		}
	}

	@Test
	void concurrentNewClientsNeverPushATierPastItsLimit() throws Exception {
		int max = 64;
		RateLimiterService service = service(1, max);
		ExecutorService pool = Executors.newFixedThreadPool(16);
		try {
			CountDownLatch start = new CountDownLatch(1);
			List<Future<?>> futures = new ArrayList<>();
			for (int t = 0; t < 16; t++) {
				int thread = t;
				futures.add(pool.submit(() -> {
					await(start);
					for (int i = 0; i < 1_000; i++) {
						service.tryConsume("ip:" + thread + "-" + i, RateLimitTier.GENERAL);
						assertThat(service.trackedClients(RateLimitTier.GENERAL)).isLessThanOrEqualTo(max);
					}
				}));
			}
			start.countDown();
			for (Future<?> future : futures) {
				future.get(30, TimeUnit.SECONDS);
			}
		} finally {
			pool.shutdownNow();
		}
		assertThat(service.trackedClients(RateLimitTier.GENERAL)).isEqualTo(max);
	}

	// ---------------------------------------------------------------- personal data

	@Test
	void storesNoRawEmailIpAddressOrAccountId() {
		RateLimiterService service = service(5, 100);
		String email = "account:jane.doe@example.test";
		String ip = "ip:203.0.113.77";
		String user = "user:7f3c9e52-2d8a-4c1b-9b7e-0d1f2a3b4c5d";
		service.tryConsume(email, RateLimitTier.AUTH_LOGIN_PER_ACCOUNT);
		service.tryConsume(ip, RateLimitTier.AUTH_LOGIN);
		service.tryConsume(user, RateLimitTier.GENERAL);

		List<String> stored = new ArrayList<>();
		for (RateLimitTier tier : RateLimitTier.values()) {
			stored.addAll(service.storedKeysForTesting(tier));
		}
		assertThat(stored).hasSize(3);
		for (String key : stored) {
			assertThat(key).doesNotContain("jane", "example", "203.0.113", "7f3c9e52", "@", ":", ".")
					.matches("[A-Za-z0-9_-]{22}");
		}
		// Keyed per process: another instance stores the same client differently.
		RateLimiterService other = service(5, 100);
		other.tryConsume(email, RateLimitTier.AUTH_LOGIN_PER_ACCOUNT);
		assertThat(other.storedKeysForTesting(RateLimitTier.AUTH_LOGIN_PER_ACCOUNT))
				.doesNotContainAnyElementsOf(service.storedKeysForTesting(RateLimitTier.AUTH_LOGIN_PER_ACCOUNT));
	}

	@Test
	void forgettingADeletedUserDropsOnlyThatUsersPerUserBudgets() {
		RateLimiterService service = service(2, 100);
		allowed(service, RateLimitingFilter.userKey("deleted"), RateLimitTier.GENERAL, 2);
		allowed(service, RateLimitingFilter.userKey("deleted"), RateLimitTier.OPENAI, 2);
		allowed(service, RateLimitingFilter.userKey("other"), RateLimitTier.GENERAL, 2);
		allowed(service, "account:deleted@example.test", RateLimitTier.AUTH_LOGIN_PER_ACCOUNT, 2);

		service.forgetUser("deleted");

		assertThat(service.trackedClients(RateLimitTier.GENERAL)).isEqualTo(1);
		assertThat(service.trackedClients(RateLimitTier.OPENAI)).isZero();
		assertThat(allowed(service, RateLimitingFilter.userKey("other"), RateLimitTier.GENERAL, 1))
				.as("another user's exhausted budget is untouched").isZero();
		assertThat(allowed(service, "account:deleted@example.test", RateLimitTier.AUTH_LOGIN_PER_ACCOUNT, 1))
				.as("the per-account login budget is kept until it expires, so deletion can't reset it")
				.isZero();
	}

	@Test
	void insideATransactionAUserIsForgottenOnlyAfterCommit() {
		RateLimiterService service = service(2, 100);
		allowed(service, RateLimitingFilter.userKey("deleted"), RateLimitTier.GENERAL, 2);

		TransactionSynchronizationManager.initSynchronization();
		service.forgetUser("deleted");
		assertThat(service.trackedClients(RateLimitTier.GENERAL)).as("not before commit").isEqualTo(1);

		List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
		TransactionSynchronizationManager.clearSynchronization();
		synchronizations.forEach(TransactionSynchronization::afterCommit);
		assertThat(service.trackedClients(RateLimitTier.GENERAL)).isZero();
	}

	@Test
	void aRolledBackDeletionKeepsTheUsersBudgets() {
		RateLimiterService service = service(2, 100);
		allowed(service, RateLimitingFilter.userKey("kept"), RateLimitTier.GENERAL, 2);

		TransactionSynchronizationManager.initSynchronization();
		service.forgetUser("kept");
		List<TransactionSynchronization> synchronizations = TransactionSynchronizationManager.getSynchronizations();
		TransactionSynchronizationManager.clearSynchronization();
		synchronizations.forEach(s -> s.afterCompletion(TransactionSynchronization.STATUS_ROLLED_BACK));

		assertThat(allowed(service, RateLimitingFilter.userKey("kept"), RateLimitTier.GENERAL, 1)).isZero();
	}

	private static void await(CountDownLatch latch) {
		try {
			latch.await();
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(e);
		}
	}

}
