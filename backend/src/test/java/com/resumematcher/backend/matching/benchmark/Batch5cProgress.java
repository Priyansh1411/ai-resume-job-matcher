package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.resumematcher.backend.matching.benchmark.Batch5cProtocol.Phase;
import com.resumematcher.backend.matching.benchmark.Batch5cProtocol.Step;

/**
 * What the Batch 5C runner has done so far: each step's latest outcome, the
 * {@code v3} versions P2 has used, and the temporary errors that may each be
 * followed by an owner-approved rerun. It sits in the private report
 * directory, owner-only, and only the runner writes it.
 *
 * <p>It guards against mistakes, not against someone editing private files:
 * the ledger stays the record of every attempt and its cost, and the runner
 * refuses if this record shows more requests than the ledger.
 */
final class Batch5cProgress {

	static final String FILE = "batch5c-progress.json";
	private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

	/**
	 * A step's runs. {@code complete}: the latest run got a reply for every
	 * case (P1: both checks passed). {@code pass}: P1 only.
	 * {@code transientErrors}: over all runs of the step. {@code stopReason}:
	 * why the latest run ended the batch (plan section 10), or null if it
	 * did not; a run that ended only with temporary errors may be rerun.
	 * {@code design}: the design the latest run used.
	 */
	record StepRecord(int runs, int requests, int transientErrors, boolean complete, Boolean pass,
			String stopReason, String instructionRole, String design, String lastFinishedAt) {
	}

	/** One P2 round: one version of the {@code v3} template. */
	record Round(String v3Sha256, String startedAt) {
	}

	record State(int version, Map<String, StepRecord> steps, List<Round> p2Rounds) {

		static State empty() {
			return new State(1, Map.of(), List.of());
		}

		boolean isEmpty() {
			return steps.isEmpty() && p2Rounds.isEmpty();
		}

		StepRecord step(Step step) {
			return steps.get(step.id);
		}

		boolean recorded(Step step) {
			return steps.containsKey(step.id);
		}

		boolean complete(Step step) {
			StepRecord r = step(step);
			return r != null && r.complete();
		}

		boolean passed(Step step) {
			StepRecord r = step(step);
			return r != null && Boolean.TRUE.equals(r.pass());
		}

		long requests() {
			return steps.values().stream().mapToLong(StepRecord::requests).sum();
		}

		/**
		 * Requests an approved rerun may use: one per recorded temporary error,
		 * or two for a P1 step, which has no cache and so sends both of its
		 * checks again.
		 */
		int rerunAllowance() {
			int allowance = 0;
			for (Map.Entry<String, StepRecord> e : steps.entrySet()) {
				allowance += (Step.of(e.getKey()).phase == Phase.P1 ? 2 : 1) * e.getValue().transientErrors();
			}
			return allowance;
		}

		boolean hasRound(String v3Sha256) {
			return p2Rounds.stream().anyMatch(r -> r.v3Sha256().equals(v3Sha256));
		}

		State withRound(String v3Sha256, String now) {
			if (hasRound(v3Sha256)) {
				return this;
			}
			List<Round> rounds = new ArrayList<>(p2Rounds);
			rounds.add(new Round(v3Sha256, now));
			return new State(version, steps, List.copyOf(rounds));
		}

		State withOutcome(Step step, int requests, int transientErrors, boolean complete, Boolean pass,
				String stopReason, String role, String design, String now) {
			Map<String, StepRecord> next = new TreeMap<>(steps);
			StepRecord before = steps.get(step.id);
			next.put(step.id, new StepRecord(before == null ? 1 : before.runs() + 1,
					(before == null ? 0 : before.requests()) + requests,
					(before == null ? 0 : before.transientErrors()) + transientErrors, complete, pass, stopReason, role,
					design, now));
			return new State(version, Map.copyOf(next), p2Rounds);
		}
	}

	private Batch5cProgress() {
	}

	static State load(Path reportDir) throws IOException {
		Path file = reportDir.resolve(FILE);
		if (!Files.exists(file, LinkOption.NOFOLLOW_LINKS)) {
			return State.empty();
		}
		if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
			throw new IllegalStateException("The Batch 5C progress record must be a regular file, not a link");
		}
		State state = MAPPER.readValue(file.toFile(), State.class);
		return new State(state.version(), state.steps() == null ? Map.of() : Map.copyOf(state.steps()),
				state.p2Rounds() == null ? List.of() : List.copyOf(state.p2Rounds()));
	}

	static void save(Path reportDir, State state) throws IOException {
		PrivateFiles.writeAtomically(reportDir.resolve(FILE), MAPPER.writeValueAsBytes(state));
	}

}
