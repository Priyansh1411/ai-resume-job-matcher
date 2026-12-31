package com.resumematcher.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import com.resumematcher.backend.extraction.DocumentRejectedException;
import com.resumematcher.backend.extraction.ExtractionLimits;
import com.resumematcher.backend.extraction.ParseDeadline;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class DocumentParsingGateTest {

	private DocumentParsingGate gate;

	@AfterEach
	void shutDown() {
		if (gate != null) {
			gate.shutdown();
		}
	}

	private static void await(CountDownLatch latch) {
		try {
			latch.await(30, TimeUnit.SECONDS);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
		}
	}

	@Test
	void runsTheParseOnAParserThreadAndReturnsItsResult() {
		gate = new DocumentParsingGate(2, Duration.ofSeconds(1), Duration.ofSeconds(5));
		AtomicReference<String> thread = new AtomicReference<>();

		String result = gate.parse(deadline -> {
			thread.set(Thread.currentThread().getName());
			deadline.check();
			return "text";
		});

		assertThat(result).isEqualTo("text");
		assertThat(thread.get()).startsWith("document-parser-");
		assertThat(gate.availablePermits()).isEqualTo(2);
	}

	@Test
	void neverRunsMoreParsesAtOnceThanItHasPermitsAndRefusesTheRestAfterTheQueueTimeout() throws Exception {
		gate = new DocumentParsingGate(2, Duration.ofMillis(200), Duration.ofSeconds(30));
		CountDownLatch running = new CountDownLatch(2);
		CountDownLatch release = new CountDownLatch(1);
		AtomicInteger concurrent = new AtomicInteger();
		AtomicInteger maxConcurrent = new AtomicInteger();
		var blocking = (java.util.function.Function<ParseDeadline, String>) deadline -> {
			maxConcurrent.accumulateAndGet(concurrent.incrementAndGet(), Math::max);
			running.countDown();
			await(release);
			concurrent.decrementAndGet();
			return "done";
		};
		CompletableFuture<String> first = CompletableFuture.supplyAsync(() -> gate.parse(blocking));
		CompletableFuture<String> second = CompletableFuture.supplyAsync(() -> gate.parse(blocking));
		assertThat(running.await(10, TimeUnit.SECONDS)).isTrue();

		long start = System.nanoTime();
		assertThatThrownBy(() -> gate.parse(deadline -> "third"))
				.isInstanceOf(ParsingCapacityExceededException.class)
				.satisfies(e -> assertThat(((ParsingCapacityExceededException) e).retryAfterSeconds()).isEqualTo(1));
		assertThat(Duration.ofNanos(System.nanoTime() - start)).isGreaterThanOrEqualTo(Duration.ofMillis(150));

		release.countDown();
		assertThat(first.get(10, TimeUnit.SECONDS)).isEqualTo("done");
		assertThat(second.get(10, TimeUnit.SECONDS)).isEqualTo("done");
		assertThat(maxConcurrent.get()).isEqualTo(2);
		assertThat(gate.<String>parse(deadline -> "after")).isEqualTo("after");
	}

	@Test
	void aParseThatStopsWhenInterruptedFreesItsPermitRightAfterTheTimeout() throws Exception {
		gate = new DocumentParsingGate(1, Duration.ofSeconds(5), Duration.ofMillis(200));

		assertThatThrownBy(() -> gate.parse(deadline -> {
			try {
				Thread.sleep(30_000);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			deadline.check();
			return "never";
		})).isInstanceOf(DocumentRejectedException.class).hasMessage(ExtractionLimits.TOO_SLOW);

		waitForPermits(1, Duration.ofSeconds(5));
		assertThat(gate.<String>parse(deadline -> "next")).isEqualTo("next");
	}

	@Test
	void aParseThatIgnoresTheTimeoutKeepsItsPermitUntilItReallyEnds() throws Exception {
		// What a timeout can't do: stop code that never checks. The request gets
		// its answer at the deadline, but the parse keeps its permit, so no more
		// than max-concurrent parses ever run at once, and later uploads are
		// refused (503) rather than started alongside it.
		gate = new DocumentParsingGate(1, Duration.ofMillis(100), Duration.ofMillis(200));
		CountDownLatch finish = new CountDownLatch(1);
		AtomicBoolean finished = new AtomicBoolean();

		long start = System.nanoTime();
		assertThatThrownBy(() -> gate.parse(deadline -> {
			// Ignores interruption, like a parser stuck in a loop without checks.
			while (true) {
				try {
					if (finish.await(10, TimeUnit.MILLISECONDS)) {
						break;
					}
				} catch (InterruptedException ignored) {
					// keeps going
				}
			}
			finished.set(true);
			return "late";
		})).isInstanceOf(DocumentRejectedException.class).hasMessage(ExtractionLimits.TOO_SLOW);
		assertThat(Duration.ofNanos(System.nanoTime() - start)).isLessThan(Duration.ofSeconds(5));

		assertThat(finished).isFalse();
		assertThat(gate.availablePermits()).isZero();
		assertThatThrownBy(() -> gate.parse(deadline -> "refused"))
				.isInstanceOf(ParsingCapacityExceededException.class);

		finish.countDown();
		waitForPermits(1, Duration.ofSeconds(5));
		assertThat(finished).isTrue();
		assertThat(gate.<String>parse(deadline -> "next")).isEqualTo("next");
	}

	@Test
	void aParseAbandonedBeforeItStartedReleasesItsPermitAndNeverRuns() throws Exception {
		// The executor is busy, so the task waits in its queue past its deadline.
		ExecutorService busy = Executors.newSingleThreadExecutor();
		CountDownLatch unblock = new CountDownLatch(1);
		busy.submit(() -> await(unblock));
		gate = new DocumentParsingGate(1, Duration.ofSeconds(1), Duration.ofMillis(200), busy);
		AtomicBoolean ran = new AtomicBoolean();

		assertThatThrownBy(() -> gate.parse(deadline -> {
			ran.set(true);
			return "never";
		})).isInstanceOf(DocumentRejectedException.class).hasMessage(ExtractionLimits.TOO_SLOW);

		assertThat(gate.availablePermits()).isEqualTo(1);
		unblock.countDown();
		assertThat(gate.<String>parse(deadline -> "next")).isEqualTo("next");
		assertThat(ran).isFalse();
		assertThat(gate.availablePermits()).isEqualTo(1);
	}

	@Test
	void passesAnErrorThroughAndStillReleasesThePermit() {
		gate = new DocumentParsingGate(1, Duration.ofSeconds(1), Duration.ofSeconds(5));
		StackOverflowError error = new StackOverflowError();

		assertThatThrownBy(() -> gate.parse(deadline -> {
			throw error;
		})).isSameAs(error);
		assertThat(gate.availablePermits()).isEqualTo(1);
	}

	@Test
	void passesTheParsesOwnExceptionsThrough() {
		gate = new DocumentParsingGate(1, Duration.ofSeconds(1), Duration.ofSeconds(5));
		DocumentRejectedException rejection = new DocumentRejectedException("encrypted", ExtractionLimits.ENCRYPTED);
		IllegalStateException failure = new IllegalStateException("boom");

		assertThatThrownBy(() -> gate.parse(deadline -> {
			throw rejection;
		})).isSameAs(rejection);
		assertThatThrownBy(() -> gate.parse(deadline -> {
			throw failure;
		})).isSameAs(failure);
		assertThat(gate.availablePermits()).isEqualTo(1);
	}

	@Test
	void givesTheParseADeadlineAtTheTimeout() {
		gate = new DocumentParsingGate(1, Duration.ofSeconds(1), Duration.ofMillis(300));

		assertThatThrownBy(() -> gate.parse(deadline -> {
			long start = System.nanoTime();
			while (System.nanoTime() - start < 10_000_000_000L) {
				deadline.check(); // must throw well before 10 s
			}
			return "never";
		})).isInstanceOf(DocumentRejectedException.class).hasMessage(ExtractionLimits.TOO_SLOW);
	}

	@Test
	void rejectsNonsensicalSettings() {
		assertThatThrownBy(() -> new DocumentParsingGate(0, Duration.ofSeconds(1), Duration.ofSeconds(1)))
				.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> new DocumentParsingGate(1, Duration.ofSeconds(1), Duration.ZERO))
				.isInstanceOf(IllegalArgumentException.class);
	}

	private void waitForPermits(int expected, Duration within) throws InterruptedException {
		long deadline = System.nanoTime() + within.toNanos();
		while (gate.availablePermits() != expected && System.nanoTime() < deadline) {
			Thread.sleep(10);
		}
		assertThat(gate.availablePermits()).isEqualTo(expected);
	}

}
