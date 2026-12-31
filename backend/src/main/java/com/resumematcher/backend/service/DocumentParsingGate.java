package com.resumematcher.backend.service;

import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import com.resumematcher.backend.extraction.DocumentRejectedException;
import com.resumematcher.backend.extraction.ExtractionLimits;
import com.resumematcher.backend.extraction.ParseDeadline;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Bounds how many uploaded documents are parsed at once, and how long a
 * request waits for one.
 *
 * <p>A parse needs one of {@code upload.parsing.max-concurrent} permits. A
 * request that can't get one within {@code upload.parsing.queue-timeout} is
 * refused ({@link ParsingCapacityExceededException}, answered with 503 and
 * {@code Retry-After}), so a burst of uploads queues briefly and then fails
 * fast instead of piling up. Each parse runs on one of the gate's own
 * threads, and the request gives up on it at {@code upload.parsing.timeout}.
 *
 * <p><b>A timeout does not stop a parse.</b> Java can't kill a thread. At the
 * deadline the parser's thread is interrupted, and the extractors stop at
 * their next check (see {@link ParseDeadline}), which they pass often in the
 * work that grows with a document. But code that never reaches a check runs
 * on. That is why the permit is held until the parse has <i>actually</i>
 * finished, not until the request gave up: however many parses overrun, no
 * more than {@code max-concurrent} ever run at once, so their combined CPU
 * and memory stay bounded (each parse's memory is bounded by
 * {@link ExtractionLimits}). While permits are held by overrunning parses,
 * new uploads get 503. The result of a parse that finishes after its
 * request gave up is discarded; nothing is written for it.
 */
@Component
public class DocumentParsingGate {

	private final Semaphore permits;
	private final ExecutorService workers;
	private final long queueTimeoutNanos;
	private final long parseTimeoutNanos;
	private final long retryAfterSeconds;

	@Autowired
	public DocumentParsingGate(
			@Value("${upload.parsing.max-concurrent:2}") int maxConcurrent,
			@Value("${upload.parsing.queue-timeout:PT5S}") Duration queueTimeout,
			@Value("${upload.parsing.timeout:PT15S}") Duration parseTimeout) {
		this(maxConcurrent, queueTimeout, parseTimeout,
				Executors.newFixedThreadPool(Math.max(1, maxConcurrent), new ParserThreadFactory()));
	}

	/** For tests: runs the parses on {@code workers}. */
	DocumentParsingGate(int maxConcurrent, Duration queueTimeout, Duration parseTimeout, ExecutorService workers) {
		if (maxConcurrent < 1 || queueTimeout.isNegative() || parseTimeout.isZero() || parseTimeout.isNegative()) {
			throw new IllegalArgumentException("upload.parsing limits must be positive");
		}
		this.permits = new Semaphore(maxConcurrent, true);
		// One thread per permit: a task is only submitted while holding one, so
		// a task waits in the executor's queue at most for a thread that has
		// just finished a parse to return to the pool.
		this.workers = workers;
		this.queueTimeoutNanos = queueTimeout.toNanos();
		this.parseTimeoutNanos = parseTimeout.toNanos();
		this.retryAfterSeconds = Math.max(1, queueTimeout.toSeconds());
	}

	/**
	 * Runs {@code parse} with a permit, on a parser thread, until its deadline.
	 *
	 * @throws ParsingCapacityExceededException if no permit became free in time
	 * @throws DocumentRejectedException if the parse rejected the document, or
	 *         did not finish by its deadline
	 * @throws RuntimeException whatever else {@code parse} threw
	 */
	public <T> T parse(Function<ParseDeadline, T> parse) {
		boolean acquired;
		try {
			acquired = permits.tryAcquire(queueTimeoutNanos, TimeUnit.NANOSECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new ParsingCapacityExceededException(retryAfterSeconds);
		}
		if (!acquired) {
			throw new ParsingCapacityExceededException(retryAfterSeconds);
		}

		ParseDeadline deadline = ParseDeadline.at(System.nanoTime() + parseTimeoutNanos);
		// Whoever claims the slot first owns the permit: the task, when it
		// starts (and releases it when the parse has really ended), or the
		// caller, when it gives up on a task that never started.
		AtomicBoolean claimed = new AtomicBoolean();
		Future<T> future;
		try {
			future = workers.submit(() -> {
				if (!claimed.compareAndSet(false, true)) {
					return null; // abandoned before it started; the caller released
				}
				try {
					return parse.apply(deadline);
				} finally {
					permits.release(); // only once the parse has really ended
				}
			});
		} catch (RejectedExecutionException e) {
			permits.release(); // shutting down
			throw new ParsingCapacityExceededException(retryAfterSeconds);
		}

		try {
			return future.get(parseTimeoutNanos, TimeUnit.NANOSECONDS);
		} catch (TimeoutException e) {
			abandon(future, claimed);
			throw new DocumentRejectedException("timeout", ExtractionLimits.TOO_SLOW);
		} catch (InterruptedException e) {
			abandon(future, claimed);
			Thread.currentThread().interrupt();
			throw new DocumentRejectedException("timeout", ExtractionLimits.TOO_SLOW);
		} catch (ExecutionException e) {
			Throwable cause = e.getCause();
			if (cause instanceof RuntimeException runtime) {
				throw runtime;
			}
			if (cause instanceof Error error) {
				throw error;
			}
			throw new IllegalStateException("Document parsing failed", cause);
		}
	}

	private void abandon(Future<?> future, AtomicBoolean claimed) {
		if (claimed.compareAndSet(false, true)) {
			permits.release(); // never started, and now never will
		}
		future.cancel(true); // a running parse is interrupted; it may not stop
	}

	/** Permits not currently held by a running parse; for tests and diagnostics. */
	int availablePermits() {
		return permits.availablePermits();
	}

	@PreDestroy
	void shutdown() {
		workers.shutdownNow();
	}

	private static final class ParserThreadFactory implements ThreadFactory {

		private final AtomicInteger count = new AtomicInteger();

		@Override
		public Thread newThread(Runnable runnable) {
			Thread thread = new Thread(runnable, "document-parser-" + count.incrementAndGet());
			thread.setDaemon(true);
			return thread;
		}

	}

}
