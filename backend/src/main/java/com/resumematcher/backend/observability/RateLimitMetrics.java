package com.resumematcher.backend.observability;

import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

/**
 * Instrumentation for the rate limiter, kept separate from {@link OpenAiMetrics}
 * since it measures a distinct concern (request admission, not provider usage).
 */
@Component
public class RateLimitMetrics {

	private final MeterRegistry meterRegistry;

	public RateLimitMetrics(MeterRegistry meterRegistry) {
		this.meterRegistry = meterRegistry;
	}

	public void recordAllowed(String tier) {
		Counter.builder("rate_limit.allowed")
				.tag("tier", tier)
				.register(meterRegistry)
				.increment();
	}

	/** Requests from clients a full tier had no room to track (they share one budget). */
	public void recordOverflow(String tier) {
		Counter.builder("rate_limit.overflow")
				.tag("tier", tier)
				.register(meterRegistry)
				.increment();
	}

	public void registerTrackedClients(String tier, java.util.function.Supplier<Number> trackedClients) {
		io.micrometer.core.instrument.Gauge.builder("rate_limit.tracked_clients", trackedClients)
				.tag("tier", tier)
				.register(meterRegistry);
	}

	public void recordRejected(String tier) {
		Counter.builder("rate_limit.rejected")
				.tag("tier", tier)
				.register(meterRegistry)
				.increment();
	}

}
