package com.resumematcher.backend.ratelimit;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Supplier;

import io.github.bucket4j.Bucket;
import io.github.bucket4j.ConsumptionProbe;
import io.github.bucket4j.TimeMeter;

/**
 * One tier's token buckets, with a hard limit on how many clients it tracks.
 *
 * <p><b>Expiry without loss.</b> A client's entry is removed only once it has
 * been idle for at least {@code idleExpiryNanos}, which callers set to no less
 * than the time an empty bucket takes to refill completely. An entry that old
 * therefore holds a full bucket, exactly like the fresh one a returning client
 * gets, so removing it never grants anyone extra requests. Consuming and
 * removing both run inside {@link ConcurrentHashMap#compute}-style calls on the
 * same key, which the map serialises: a request can't consume from an entry
 * that is being removed at that moment, and then be forgotten.
 *
 * <p><b>Saturation.</b> When {@code maxEntries} clients are tracked and none
 * of them has been idle long enough to remove, a new client gets no bucket of
 * its own: every such client shares one overflow bucket with the tier's normal
 * per-client limit. Under a flood of distinct keys this throttles new clients
 * more strictly, never less, and memory stays bounded. Clients already tracked
 * are unaffected.
 *
 * <p>Keys are opaque to this class; {@link RateLimiterService} passes keyed
 * hashes, never raw client identifiers.
 */
final class BoundedBucketStore {

	/** How often, at most, a request that finds the store full triggers a sweep. */
	private static final long INLINE_SWEEP_MIN_INTERVAL_NANOS = 1_000_000_000L;

	private final int maxEntries;
	private final long idleExpiryNanos;
	private final TimeMeter timeMeter;
	private final Supplier<Bucket> bucketFactory;
	private final ConcurrentHashMap<String, Entry> entries = new ConcurrentHashMap<>();
	private final AtomicInteger size = new AtomicInteger();
	private final Bucket overflowBucket;
	private final AtomicLong lastInlineSweepNanos;

	private static final class Entry {

		private final Bucket bucket;
		private long lastAccessNanos; // read and written only inside the map's per-key compute calls

		private Entry(Bucket bucket, long now) {
			this.bucket = bucket;
			this.lastAccessNanos = now;
		}

	}

	/** The result of one attempt; {@code shared} when it came from the overflow bucket. */
	record Outcome(ConsumptionProbe probe, boolean shared) {
	}

	BoundedBucketStore(int maxEntries, long idleExpiryNanos, TimeMeter timeMeter, Supplier<Bucket> bucketFactory) {
		if (maxEntries < 1 || idleExpiryNanos < 1) {
			throw new IllegalArgumentException("maxEntries and idleExpiryNanos must be positive");
		}
		this.maxEntries = maxEntries;
		this.idleExpiryNanos = idleExpiryNanos;
		this.timeMeter = timeMeter;
		this.bucketFactory = bucketFactory;
		this.overflowBucket = bucketFactory.get();
		this.lastInlineSweepNanos = new AtomicLong(timeMeter.currentTimeNanos() - INLINE_SWEEP_MIN_INTERVAL_NANOS);
	}

	Outcome tryConsume(String key) {
		ConsumptionProbe probe = consumeTracked(key);
		if (probe == null && sweepIfDue()) {
			probe = consumeTracked(key);
		}
		if (probe != null) {
			return new Outcome(probe, false);
		}
		return new Outcome(overflowBucket.tryConsumeAndReturnRemaining(1), true);
	}

	/** @return the probe, or null if the key isn't tracked and there is no room to track it */
	private ConsumptionProbe consumeTracked(String key) {
		ConsumptionProbe[] probe = new ConsumptionProbe[1];
		entries.compute(key, (k, existing) -> {
			long now = timeMeter.currentTimeNanos();
			Entry entry = existing;
			if (entry == null) {
				if (!reserveSlot()) {
					return null; // stays absent
				}
				entry = new Entry(bucketFactory.get(), now);
			}
			entry.lastAccessNanos = now;
			probe[0] = entry.bucket.tryConsumeAndReturnRemaining(1);
			return entry;
		});
		return probe[0];
	}

	private boolean reserveSlot() {
		while (true) {
			int current = size.get();
			if (current >= maxEntries) {
				return false;
			}
			if (size.compareAndSet(current, current + 1)) {
				return true;
			}
		}
	}

	private boolean sweepIfDue() {
		long now = timeMeter.currentTimeNanos();
		long last = lastInlineSweepNanos.get();
		if (now - last < INLINE_SWEEP_MIN_INTERVAL_NANOS || !lastInlineSweepNanos.compareAndSet(last, now)) {
			return false;
		}
		return sweep() > 0;
	}

	/**
	 * Removes every entry idle for at least the expiry period.
	 *
	 * @return how many were removed
	 */
	int sweep() {
		int removed = 0;
		for (String key : entries.keySet()) {
			boolean[] expired = new boolean[1];
			entries.computeIfPresent(key, (k, entry) -> {
				if (timeMeter.currentTimeNanos() - entry.lastAccessNanos >= idleExpiryNanos) {
					expired[0] = true;
					size.decrementAndGet();
					return null;
				}
				return entry;
			});
			if (expired[0]) {
				removed++;
			}
		}
		return removed;
	}

	/** Forgets the key at once, whatever its state. */
	void remove(String key) {
		entries.computeIfPresent(key, (k, entry) -> {
			size.decrementAndGet();
			return null;
		});
	}

	int size() {
		return size.get();
	}

	int maxEntries() {
		return maxEntries;
	}

	/** Tests only: the stored keys, to show no raw identifier is among them. */
	Set<String> keysForTesting() {
		return Set.copyOf(entries.keySet());
	}

}
