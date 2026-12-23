package com.resumematcher.backend.matching.benchmark;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Wall-clock time of each provider call a live harness makes (cache hits are
 * never timed), for the latency part of a report. Includes the client's own
 * checks and the budget ledger's file I/O, not only the network.
 */
final class CallTimer {

	private final List<Long> millis = new ArrayList<>();

	<T> T time(Supplier<T> call) {
		long start = System.nanoTime();
		try {
			return call.get();
		} finally {
			synchronized (millis) {
				millis.add((System.nanoTime() - start) / 1_000_000);
			}
		}
	}

	ObjectNode summary() {
		ObjectNode node = new ObjectMapper().createObjectNode();
		List<Long> sorted;
		synchronized (millis) {
			sorted = millis.stream().sorted().toList();
		}
		node.put("timedCalls", sorted.size());
		node.put("scope", "Wall clock per provider call, including client checks and ledger I/O; failures included.");
		if (!sorted.isEmpty()) {
			node.put("minMs", sorted.get(0));
			node.put("medianMs", sorted.size() % 2 == 1 ? sorted.get(sorted.size() / 2)
					: (sorted.get(sorted.size() / 2 - 1) + sorted.get(sorted.size() / 2)) / 2);
			node.put("maxMs", sorted.get(sorted.size() - 1));
			node.put("totalMs", sorted.stream().mapToLong(Long::longValue).sum());
		}
		return node;
	}

}
