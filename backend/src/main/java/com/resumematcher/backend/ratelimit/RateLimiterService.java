package com.resumematcher.backend.ratelimit;

import java.time.Duration;
import java.util.EnumMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import com.resumematcher.backend.observability.RateLimitMetrics;
import io.github.bucket4j.Bandwidth;
import io.github.bucket4j.Bucket;
import io.github.bucket4j.TimeMeter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * Owns all bucket storage/enforcement. Callers only see {@link RateLimitTier} and
 * {@link RateLimitDecision} - no Bucket4j type crosses this boundary - so a future
 * move to a distributed store (e.g. Redis-backed buckets) only touches this class,
 * never {@link RateLimitingFilter} or any controller.
 *
 * <p>Each tier tracks at most {@code rate-limit.max-tracked-clients-per-tier}
 * clients ({@link BoundedBucketStore}): an entry expires once it has been idle
 * long enough for its bucket to refill completely, which loses nothing, and
 * a full tier makes new clients share one strict budget rather than grow
 * memory. Clients are stored under a keyed hash ({@link ClientKeyHasher}),
 * never as the email address, IP address or account id they are keyed on.
 *
 * <p>In memory, per backend process: a restart forgets every bucket (every
 * client starts with a full budget again), and several backend instances
 * would each enforce their own limits.
 */
@Service
public class RateLimiterService {

	private static final Logger log = LoggerFactory.getLogger(RateLimiterService.class);

	public static final int DEFAULT_MAX_TRACKED_CLIENTS_PER_TIER = 10_000;

	/** Every tier refills its whole capacity over this period. */
	private static final Duration REFILL_PERIOD = Duration.ofMinutes(1);

	/**
	 * How long an entry must be idle before it is removed: a full refill period
	 * (an empty bucket is full again by then) plus a margin.
	 */
	static final Duration IDLE_EXPIRY = REFILL_PERIOD.plusSeconds(5);

	private static final long OVERFLOW_WARNING_INTERVAL_NANOS = Duration.ofMinutes(1).toNanos();

	private final boolean enabled;
	private final RateLimitMetrics rateLimitMetrics;
	private final ClientKeyHasher hasher = new ClientKeyHasher();
	private final Map<RateLimitTier, BoundedBucketStore> stores = new EnumMap<>(RateLimitTier.class);
	private final TimeMeter timeMeter;
	private final AtomicLong lastOverflowWarningNanos;

	@Autowired
	public RateLimiterService(
			@Value("${rate-limit.enabled:true}") boolean enabled,
			@Value("${rate-limit.general.requests-per-minute:60}") int generalRequestsPerMinute,
			@Value("${rate-limit.openai.requests-per-minute:10}") int openAiRequestsPerMinute,
			@Value("${rate-limit.auth-login.requests-per-minute:5}") int authLoginRequestsPerMinute,
			@Value("${rate-limit.auth-register.requests-per-minute:3}") int authRegisterRequestsPerMinute,
			@Value("${rate-limit.auth-login-per-account.requests-per-minute:5}") int authLoginPerAccountRequestsPerMinute,
			@Value("${rate-limit.max-tracked-clients-per-tier:" + DEFAULT_MAX_TRACKED_CLIENTS_PER_TIER + "}")
			int maxTrackedClientsPerTier,
			RateLimitMetrics rateLimitMetrics) {
		this(enabled, generalRequestsPerMinute, openAiRequestsPerMinute, authLoginRequestsPerMinute,
				authRegisterRequestsPerMinute, authLoginPerAccountRequestsPerMinute, maxTrackedClientsPerTier,
				TimeMeter.SYSTEM_NANOTIME, rateLimitMetrics);
	}

	public RateLimiterService(boolean enabled, int generalRequestsPerMinute, int openAiRequestsPerMinute,
			int authLoginRequestsPerMinute, int authRegisterRequestsPerMinute,
			int authLoginPerAccountRequestsPerMinute, RateLimitMetrics rateLimitMetrics) {
		this(enabled, generalRequestsPerMinute, openAiRequestsPerMinute, authLoginRequestsPerMinute,
				authRegisterRequestsPerMinute, authLoginPerAccountRequestsPerMinute,
				DEFAULT_MAX_TRACKED_CLIENTS_PER_TIER, TimeMeter.SYSTEM_NANOTIME, rateLimitMetrics);
	}

	/** With a controllable clock, for tests. */
	RateLimiterService(boolean enabled, int generalRequestsPerMinute, int openAiRequestsPerMinute,
			int authLoginRequestsPerMinute, int authRegisterRequestsPerMinute,
			int authLoginPerAccountRequestsPerMinute, int maxTrackedClientsPerTier, TimeMeter timeMeter,
			RateLimitMetrics rateLimitMetrics) {
		if (maxTrackedClientsPerTier < 1) {
			throw new IllegalArgumentException("rate-limit.max-tracked-clients-per-tier must be positive");
		}
		this.enabled = enabled;
		this.rateLimitMetrics = rateLimitMetrics;
		this.timeMeter = timeMeter;
		this.lastOverflowWarningNanos = new AtomicLong(timeMeter.currentTimeNanos() - OVERFLOW_WARNING_INTERVAL_NANOS);
		Map<RateLimitTier, Integer> limits = Map.of(
				RateLimitTier.GENERAL, generalRequestsPerMinute,
				RateLimitTier.OPENAI, openAiRequestsPerMinute,
				RateLimitTier.AUTH_LOGIN, authLoginRequestsPerMinute,
				RateLimitTier.AUTH_REGISTER, authRegisterRequestsPerMinute,
				RateLimitTier.AUTH_LOGIN_PER_ACCOUNT, authLoginPerAccountRequestsPerMinute);
		for (RateLimitTier tier : RateLimitTier.values()) {
			int requestsPerMinute = limits.get(tier);
			BoundedBucketStore store = new BoundedBucketStore(maxTrackedClientsPerTier, IDLE_EXPIRY.toNanos(),
					timeMeter, () -> newBucket(requestsPerMinute, timeMeter));
			stores.put(tier, store);
			rateLimitMetrics.registerTrackedClients(tagOf(tier), store::size);
		}
	}

	public RateLimitDecision tryConsume(String clientKey, RateLimitTier tier) {
		if (!enabled) {
			return new RateLimitDecision(true, 0);
		}

		BoundedBucketStore.Outcome outcome = stores.get(tier).tryConsume(hasher.hash(clientKey));
		String tierTag = tagOf(tier);
		if (outcome.shared()) {
			rateLimitMetrics.recordOverflow(tierTag);
			warnAboutOverflow(tier);
		}

		if (outcome.probe().isConsumed()) {
			rateLimitMetrics.recordAllowed(tierTag);
			return new RateLimitDecision(true, 0);
		}

		rateLimitMetrics.recordRejected(tierTag);
		long retryAfterSeconds = Math.max(1, outcome.probe().getNanosToWaitForRefill() / 1_000_000_000);
		return new RateLimitDecision(false, retryAfterSeconds);
	}

	/**
	 * Forgets a deleted account's per-user request budgets (keyed on its id),
	 * once the deletion has committed - straight away outside a transaction.
	 * Safe to drop: a deleted account's tokens no longer authenticate, so no
	 * request can be counted against them again. The per-account login budget,
	 * keyed on the email address, is left to expire on its own, so deleting an
	 * account can't be used to reset it.
	 */
	public void forgetUser(String userId) {
		Runnable forget = () -> {
			String key = hasher.hash(RateLimitingFilter.userKey(userId));
			stores.get(RateLimitTier.GENERAL).remove(key);
			stores.get(RateLimitTier.OPENAI).remove(key);
		};
		if (TransactionSynchronizationManager.isSynchronizationActive()) {
			TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
				@Override
				public void afterCommit() {
					forget.run();
				}
			});
		} else {
			forget.run();
		}
	}

	/**
	 * Removes every idle entry. Runs on a schedule so memory is also freed
	 * while the backend is quiet; a request that finds its tier full also
	 * triggers one, at most once a second.
	 */
	@Scheduled(initialDelayString = "${rate-limit.sweep-interval:PT1M}",
			fixedDelayString = "${rate-limit.sweep-interval:PT1M}")
	public void sweepIdleClients() {
		int removed = 0;
		for (BoundedBucketStore store : stores.values()) {
			removed += store.sweep();
		}
		if (removed > 0) {
			log.debug("Rate limiter: removed {} idle client entries", removed);
		}
	}

	int trackedClients(RateLimitTier tier) {
		return stores.get(tier).size();
	}

	Set<String> storedKeysForTesting(RateLimitTier tier) {
		return stores.get(tier).keysForTesting();
	}

	private void warnAboutOverflow(RateLimitTier tier) {
		long now = timeMeter.currentTimeNanos();
		long last = lastOverflowWarningNanos.get();
		if (now - last >= OVERFLOW_WARNING_INTERVAL_NANOS && lastOverflowWarningNanos.compareAndSet(last, now)) {
			// No client identifier: only the tier and its limit.
			log.warn("Rate limiter tier {} is tracking its maximum of {} clients; new clients share one budget "
					+ "until entries expire", tagOf(tier), stores.get(tier).maxEntries());
		}
	}

	private static String tagOf(RateLimitTier tier) {
		return tier.name().toLowerCase(java.util.Locale.ROOT);
	}

	private static Bucket newBucket(int requestsPerMinute, TimeMeter timeMeter) {
		Bandwidth limit = Bandwidth.builder()
				.capacity(requestsPerMinute)
				.refillGreedy(requestsPerMinute, REFILL_PERIOD)
				.build();
		return Bucket.builder().withCustomTimePrecision(timeMeter).addLimit(limit).build();
	}

}
