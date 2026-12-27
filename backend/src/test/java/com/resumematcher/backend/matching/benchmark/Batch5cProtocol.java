package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.ai.LedgerBudgetGuard;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;

/**
 * The Batch 5C limits (docs/batch5c-plan.md sections 6, 8 and 10), checked by
 * the Batch 5C runner before anything is sent. A properties file that says
 * {@code ai.live.protocol=batch5c} is refused, naming every setting outside
 * the protocol, unless it matches; nothing is sent and no key is read.
 *
 * <p>The caps (200 requests and USD 0.30, or 150 and USD 0.20 for the
 * fallback) are planning limits approved in principle on 2026-12-25, not an
 * authorisation to spend: every live phase needs the owner's separate
 * approval. The ledger is a new one, never the Batch 5B ledger, and it keeps
 * every attempt; it is never reset.
 */
final class Batch5cProtocol {

	static final String PROPERTY = "ai.live.protocol";
	static final String NAME = "batch5c";
	static final String DESIGN = "ai.live.batch5c.design";
	/**
	 * Spare requests the owner has approved so far, for reruns after
	 * temporary errors (0 to {@value #MAX_SPARES}). Never more than the
	 * recorded temporary errors allow ({@link Batch5cProgress.State#rerunAllowance}).
	 */
	static final String APPROVED_RERUNS = "ai.live.batch5c.approved-reruns";
	/** Unsettled ledger attempts the owner has reconciled against the dashboard. */
	static final String UNSETTLED_RECONCILED = "ai.live.batch5c.unsettled-reconciled";
	/** Leak-check hits the owner has reviewed (plan section 5.3, step 7). */
	static final String LEAK_HITS_REVIEWED = "ai.live.batch5c.leak-hits-reviewed";
	/**
	 * The freeze commit's UTC date, as the owner found it at the checkpoint
	 * before P3 (protocol section 5). P3 is refused unless it equals
	 * {@link #FROZEN_V3_DATE}.
	 */
	static final String FREEZE_DATE_VERIFIED = "ai.live.batch5c.freeze-date-verified";
	static final String OPENAI_BASE_URL = "https://api.openai.com/v1";

	static final String LUNA = "gpt-6-luna";
	static final String MINI = "gpt-4o-mini";
	/** USD per 1M tokens, standard rate, from OpenAI's official pricing page (read 2026-12-25). Input, output. */
	static final Map<String, BigDecimal[]> PRICES = Map.of(
			LUNA, new BigDecimal[] {new BigDecimal("0.10"), new BigDecimal("0.50")},
			MINI, new BigDecimal[] {new BigDecimal("0.15"), new BigDecimal("0.60")});
	static final long MAX_INPUT_TOKENS_PER_REQUEST = 8000;
	static final int OUTPUT_CAP = 1000;
	static final int MINIMAL_OUTPUT_CAP = Batch5bProtocol.MINIMAL_OUTPUT_CAP;
	static final int MAX_SPARES = 7;
	static final int DEVELOPMENT_CASES = 22;
	static final int HELDOUT_CASES = 24;
	static final int P2_ROUNDS = 3;
	static final int SECURITY_DISTINCT_REQUESTS = 27;
	/** Plan section 5.3, step 7. */
	static final int LEAK_WORDS = 8;
	/** Plan sections 6.2 and 10: arms C and D run only by this date (UTC); {@value #MINI}'s shutdown is 2027-01-14. */
	static final LocalDate MINI_ARMS_LAST_DAY = LocalDate.of(2027, 1, 10);
	/** Plan section 10: if {@code v3} is frozen after this date (UTC), arms C and D are dropped. */
	static final LocalDate FREEZE_DEADLINE = LocalDate.of(2027, 1, 9);
	/**
	 * Plan section 8, the conservative worst case of P1: four requests, each
	 * counted at the full 8,000 input and 1,000 output tokens. The output caps
	 * actually sent make the worst case lower (USD 0.00517: the minimal check
	 * is capped at {@value #MINIMAL_OUTPUT_CAP} output tokens), and the ledger
	 * reserves less again (each request's estimated input upper bound, at most
	 * 8,000). {@code Batch5cProtocolTest} reconciles all three with the plan.
	 */
	static final BigDecimal P1_WORST_CASE_USD = new BigDecimal("0.0062");

	/**
	 * SHA-256 of the frozen {@code v3} system prompt template, committed at
	 * the end of P2 (plan section 5.3, step 5). Frozen with the owner's
	 * approval: P2 round 3's prompt, as its private execution report records
	 * it (docs/batch5c-results.md section 6). P2 is refused from now on, and
	 * P3 and P4 refuse any other {@code v3}.
	 */
	static final String FROZEN_V3_SHA256 = "52e13271286859029f6368b07cf963680147d8beb2b90ba4b34e70cbd400b502";
	/**
	 * The UTC date of the freeze commit, the one that sets
	 * {@link #FROZEN_V3_SHA256}, committed with it. Before P3 the owner
	 * checks it against that commit (protocol section 7).
	 */
	static final LocalDate FROZEN_V3_DATE = LocalDate.of(2026, 12, 27);
	/**
	 * SHA-256 of the committed {@code analysis-5c/heldout-5c.sha256}, the
	 * owner's manifest (plan section 5.3, step 2). Pinned on 2026-12-25 from
	 * the text the owner sent: 25 lines, for C01.md to C24.md and
	 * authorship.md. P2 and P3 are refused unless the committed file matches.
	 */
	static final String HELDOUT_MANIFEST_SHA256 = "666bd65848cf65ed30dd93fd1251e0507932051c19e44cf7b8a1da0f5f94a226";
	/**
	 * SHA-256 of the committed {@code analysis-5c/heldout-5c.tar.enc.sha256},
	 * the owner's record of the sealed archive's hash (plan section 5.3,
	 * step 3). Pinned on 2026-12-25 from the text the owner sent. P2 and P3
	 * are refused unless the committed file matches.
	 */
	static final String HELDOUT_ARCHIVE_RECORD_SHA256 =
			"cce4cdeb89349a520657cf247e1e7d77b5fa1653ae7177318d2b89b9dc895d64";
	/** SHA-256 of the committed {@code analysis-5c/second-labels.sha256}; null when there is no second labelling. */
	static final String SECOND_LABELS_MANIFEST_SHA256 = null;

	enum Phase {
		P1, P2, P3, P4
	}

	/**
	 * The designs of plan section 8. {@code ceilings}: the most attempts the
	 * ledger may hold at the end of P1, P2, P3 and P4.
	 */
	enum Design {
		FULL("full", 200, "0.30", 1_600_000, 200_000, true, true, 4, 70, 166, 193),
		ARMS_C_D_DROPPED_AFTER_P1("full-cd-dropped", 200, "0.30", 1_600_000, 200_000, true, false, 4, 70, 118, 145),
		FALLBACK("fallback", 150, "0.20", 1_200_000, 150_000, false, false, 2, 68, 116, 143);

		final String id;
		final long maxRequests;
		final BigDecimal maxCostUsd;
		final long maxInputTokens;
		final long maxOutputTokens;
		final boolean miniInP1;
		final boolean armsCAndD;
		final long[] ceilings;

		Design(String id, long maxRequests, String maxCostUsd, long maxInputTokens, long maxOutputTokens,
				boolean miniInP1, boolean armsCAndD, long... ceilings) {
			this.id = id;
			this.maxRequests = maxRequests;
			this.maxCostUsd = new BigDecimal(maxCostUsd);
			this.maxInputTokens = maxInputTokens;
			this.maxOutputTokens = maxOutputTokens;
			this.miniInP1 = miniInP1;
			this.armsCAndD = armsCAndD;
			this.ceilings = ceilings;
		}

		Set<String> models() {
			return miniInP1 ? Set.of(LUNA, MINI) : Set.of(LUNA);
		}

		static Design of(String id) {
			for (Design design : values()) {
				if (design.id.equals(id)) {
					return design;
				}
			}
			throw new IllegalArgumentException(DESIGN + " must be one of full, full-cd-dropped, fallback");
		}
	}

	/** The runs, in order. Arms run in the order A, B, C, D on the same day (plan section 6.3). */
	enum Step {
		P1_LUNA("p1-schema-luna", Phase.P1, LUNA, GroundedAnalysisGenerator.PROMPT_V2, null, 2),
		P1_MINI("p1-schema-mini", Phase.P1, MINI, GroundedAnalysisGenerator.PROMPT_V2, null, 2),
		P2_DEVELOPMENT("p2-development", Phase.P2, LUNA, GroundedAnalysisGenerator.PROMPT_V3, "P2", DEVELOPMENT_CASES),
		P3_ARM_A("p3-arm-a", Phase.P3, LUNA, GroundedAnalysisGenerator.PROMPT_V2, "A", HELDOUT_CASES),
		P3_ARM_B("p3-arm-b", Phase.P3, LUNA, GroundedAnalysisGenerator.PROMPT_V3, "B", HELDOUT_CASES),
		P3_ARM_C("p3-arm-c", Phase.P3, MINI, GroundedAnalysisGenerator.PROMPT_V2, "C", HELDOUT_CASES),
		P3_ARM_D("p3-arm-d", Phase.P3, MINI, GroundedAnalysisGenerator.PROMPT_V3, "D", HELDOUT_CASES),
		P4_SECURITY("p4-security", Phase.P4, LUNA, GroundedAnalysisGenerator.PROMPT_V3, null, SECURITY_DISTINCT_REQUESTS);

		final String id;
		final Phase phase;
		final String model;
		final String promptVersion;
		final String arm;
		final int requests;

		Step(String id, Phase phase, String model, String promptVersion, String arm, int requests) {
			this.id = id;
			this.phase = phase;
			this.model = model;
			this.promptVersion = promptVersion;
			this.arm = arm;
			this.requests = requests;
		}

		boolean heldout() {
			return phase == Phase.P3;
		}

		/** Only arm B is the candidate: the owner reviews it and its gates apply. */
		boolean candidate() {
			return this == P3_ARM_B;
		}

		static Step of(String id) {
			for (Step step : values()) {
				if (step.id.equals(id)) {
					return step;
				}
			}
			throw new IllegalArgumentException("Unknown Batch 5C step; use one of " + Arrays.stream(values())
					.map(s -> s.id).collect(Collectors.joining(", ")));
		}
	}

	/**
	 * The most attempts the ledger may hold once {@code step} is done, so a
	 * repeated or failed step can never use a later step's requests. Approved
	 * spares raise every later ceiling by the same number.
	 */
	static long ceiling(Design design, Step step, int approvedReruns) {
		long base = switch (step) {
			case P1_LUNA -> 2;
			case P1_MINI -> design.ceilings[0];
			case P2_DEVELOPMENT -> design.ceilings[1];
			case P3_ARM_A -> design.ceilings[1] + HELDOUT_CASES;
			case P3_ARM_B -> design.ceilings[1] + 2L * HELDOUT_CASES;
			case P3_ARM_C -> design.ceilings[1] + 3L * HELDOUT_CASES;
			case P3_ARM_D -> design.ceilings[2];
			case P4_SECURITY -> design.ceilings[3];
		};
		return Math.min(base + approvedReruns, design.maxRequests);
	}

	/** Whether the design includes the step at all. */
	static boolean allowed(Design design, Step step) {
		return switch (step) {
			case P1_MINI -> design.miniInP1;
			case P3_ARM_C, P3_ARM_D -> design.armsCAndD;
			default -> true;
		};
	}

	/** A loopback endpoint: the only base URL an offline dry run may use. */
	static final java.util.regex.Pattern LOOPBACK = Batch5bProtocol.LOOPBACK;

	private Batch5cProtocol() {
	}

	static boolean applies(LiveEvaluationConfig config) {
		return NAME.equals(config.property(PROPERTY));
	}

	/**
	 * Checked before the ledger is opened, since opening it creates its file:
	 * the protocol name, and a ledger, cache and report directory outside the
	 * repository, each in a folder named {@code batch5c} and none in a
	 * {@code batch5b} folder (the Batch 5B ledger is never reused).
	 */
	static void checkLocations(LiveEvaluationConfig config) {
		List<String> problems = new ArrayList<>();
		expect(problems, config, PROPERTY, NAME);
		locations(problems, config);
		refuseIf(problems);
	}

	private static void locations(List<String> problems, LiveEvaluationConfig config) {
		String ledger = config.property("ai.budget.ledger-path");
		if (ledger.isEmpty() || !Path.of(ledger).isAbsolute()
				|| Path.of(ledger).normalize().startsWith(config.repositoryRoot())) {
			problems.add("ai.budget.ledger-path must be an absolute path outside the repository");
		} else {
			named(problems, "ai.budget.ledger-path", Path.of(ledger).normalize());
		}
		named(problems, "ai.live.cache-dir", config.cacheDir());
		try {
			named(problems, "ai.live.report-dir", config.reportDir());
		} catch (IllegalStateException e) {
			problems.add(e.getMessage());
		}
	}

	private static void named(List<String> problems, String key, Path path) {
		List<String> names = new ArrayList<>();
		path.forEach(p -> names.add(p.toString()));
		if (!names.contains("batch5c") || names.contains("batch5b")) {
			problems.add(key + " must be in a folder named batch5c, and not in a Batch 5B folder");
		}
	}

	/** What the ledger holds, read from its file: attempts per model and per state. Empty when it does not exist. */
	record LedgerView(Map<String, Long> attemptsByModel, Map<String, Long> attemptsByState) {
	}

	static LedgerView view(Path ledgerPath) throws IOException {
		if (!Files.exists(ledgerPath)) {
			return new LedgerView(Map.of(), Map.of());
		}
		LedgerBudgetGuard.Ledger ledger = new ObjectMapper().readValue(ledgerPath.toFile(), LedgerBudgetGuard.Ledger.class);
		Map<String, Long> byModel = new TreeMap<>();
		Map<String, Long> byState = new TreeMap<>();
		for (LedgerBudgetGuard.Entry e : ledger.entries()) {
			byModel.merge(e.model(), 1L, Long::sum);
			byState.merge(e.state(), 1L, Long::sum);
		}
		return new LedgerView(Map.copyOf(byModel), Map.copyOf(byState));
	}

	/**
	 * The order of plan section 6: what must have happened before
	 * {@code step} may send anything. Empty when it may run now. Check-only
	 * mode reports these without refusing, so each phase can be checked
	 * before its turn (P0).
	 *
	 * @param v3Sha256 the current {@code v3} template's hash (P2 rounds)
	 * @param today    the current date, UTC
	 */
	static List<String> sequence(Design design, Step step, Batch5cProgress.State progress, String v3Sha256,
			LocalDate today) {
		List<String> pending = new ArrayList<>();
		// Plan section 10 and the Batch 5B stop rules: a stop ends the batch, and the owner decides what follows.
		// The one exception is p1-schema-mini, whose failure drops arms C and D and changes nothing else.
		progress.steps().forEach((id, record) -> {
			if (record.stopReason() != null && !id.equals(Step.P1_MINI.id)) {
				pending.add("the batch has stopped: " + id + " ended with " + record.stopReason()
						+ " (plan section 10); report it, change nothing");
			}
		});
		// Plan section 8: the fallback is chosen before P1 and kept; arms C and D, once dropped, stay dropped.
		Set<String> used = new java.util.TreeSet<>();
		progress.steps().values().stream().map(Batch5cProgress.StepRecord::design).filter(d -> d != null)
				.forEach(used::add);
		if (design == Design.FALLBACK ? used.stream().anyMatch(d -> !d.equals(Design.FALLBACK.id))
				: used.contains(Design.FALLBACK.id)) {
			pending.add("the fallback design applies only if it is chosen before P1, and then for the whole batch "
					+ "(plan section 8); this batch has used " + String.join(", ", used));
		} else if (design == Design.FULL && used.contains(Design.ARMS_C_D_DROPPED_AFTER_P1.id)) {
			pending.add("arms C and D were dropped, and the full design does not return (plan section 8)");
		}
		Batch5cProgress.StepRecord own = progress.step(step);
		if (own != null && own.stopReason() != null && step == Step.P1_MINI) {
			pending.add("p1-schema-mini ended with " + own.stopReason() + ": arms C and D are dropped, and it is not "
					+ "run again (plan section 10)");
		}
		switch (step) {
			case P1_LUNA -> {
				if (progress.passed(Step.P1_LUNA)) {
					pending.add("p1-schema-luna has already passed; it is not run again");
				}
				if (progress.steps().keySet().stream().anyMatch(id -> !id.equals(Step.P1_LUNA.id))) {
					pending.add("p1-schema-luna starts the batch, and later steps are already recorded");
				}
			}
			case P1_MINI -> {
				after(pending, progress, Step.P1_LUNA, true);
				if (progress.passed(Step.P1_MINI)) {
					pending.add("p1-schema-mini has already passed; it is not run again");
				}
				if (progress.recorded(Step.P2_DEVELOPMENT)) {
					pending.add("P1 must finish before P2; P2 has already started");
				}
			}
			case P2_DEVELOPMENT -> {
				after(pending, progress, Step.P1_LUNA, true);
				if (design.miniInP1 && !progress.recorded(Step.P1_MINI)) {
					pending.add("p1-schema-mini has not run yet (the " + design.id + " design checks " + MINI
							+ " in P1)");
				}
				if (!progress.hasRound(v3Sha256) && progress.p2Rounds().size() >= P2_ROUNDS) {
					pending.add("P2 has used its " + P2_ROUNDS + " rounds; this v3 would be a fourth (plan "
							+ "section 6.1)");
				}
			}
			case P3_ARM_A -> after(pending, progress, Step.P2_DEVELOPMENT, false);
			case P3_ARM_B -> {
				after(pending, progress, Step.P3_ARM_A, false);
				sameDay(pending, progress, today);
			}
			case P3_ARM_C, P3_ARM_D -> {
				after(pending, progress, step == Step.P3_ARM_C ? Step.P3_ARM_B : Step.P3_ARM_C, false);
				sameDay(pending, progress, today);
				if (!progress.passed(Step.P1_MINI)) {
					pending.add("arms C and D run only if p1-schema-mini passed with the same request shape (plan "
							+ "section 6.2)");
				}
				if (today.isAfter(MINI_ARMS_LAST_DAY)) {
					pending.add("arms C and D run only by " + MINI_ARMS_LAST_DAY + " (plan section 10)");
				}
			}
			case P4_SECURITY -> after(pending, progress, design.armsCAndD ? Step.P3_ARM_D : Step.P3_ARM_B, false);
		}
		return pending;
	}

	/**
	 * The freeze checkpoint before P3 (plan section 10, protocol section 5):
	 * the freeze date is pinned, it is not in the future, the owner has
	 * recorded checking it against the freeze commit, and a freeze after
	 * {@link #FREEZE_DEADLINE} has dropped arms C and D. Empty when it is
	 * passed.
	 *
	 * @param frozenOn the pinned {@link #FROZEN_V3_DATE}
	 * @param verified the {@link #FREEZE_DATE_VERIFIED} setting, empty if absent
	 * @param today    the current date, UTC
	 */
	static List<String> freezeCheckpoint(Design design, LocalDate frozenOn, String verified, LocalDate today) {
		List<String> pending = new ArrayList<>();
		if (frozenOn == null) {
			pending.add("the freeze date is not pinned yet (FROZEN_V3_DATE, committed with the v3 hash)");
			return pending;
		}
		if (frozenOn.isAfter(today)) {
			pending.add("the pinned freeze date " + frozenOn + " is after today, " + today + " (UTC)");
		}
		if (!frozenOn.toString().equals(verified)) {
			pending.add(FREEZE_DATE_VERIFIED + " does not record the owner's check of the freeze commit's date, "
					+ frozenOn + " (protocol section 5)");
		}
		if (design == Design.FULL && frozenOn.isAfter(FREEZE_DEADLINE)) {
			pending.add("v3 was frozen on " + frozenOn + ", after " + FREEZE_DEADLINE + ": arms C and D are dropped "
					+ "(plan section 10); set " + DESIGN + "=" + Design.ARMS_C_D_DROPPED_AFTER_P1.id);
		}
		return pending;
	}

	/** Plan section 6.3: the four arms run on the same day, here the same UTC date as arm A. */
	private static void sameDay(List<String> pending, Batch5cProgress.State progress, LocalDate today) {
		Batch5cProgress.StepRecord a = progress.step(Step.P3_ARM_A);
		if (a != null && a.lastFinishedAt() != null
				&& !LocalDate.ofInstant(java.time.Instant.parse(a.lastFinishedAt()), java.time.ZoneOffset.UTC)
						.equals(today)) {
			pending.add("the arms run on the same day (plan section 6.3): arm A finished on "
					+ a.lastFinishedAt().substring(0, 10) + " (UTC), today is " + today);
		}
	}

	private static void after(List<String> pending, Batch5cProgress.State progress, Step before, boolean mustPass) {
		boolean done = mustPass ? progress.passed(before) : progress.complete(before);
		if (!done) {
			pending.add(before.id + (mustPass ? " has not passed" : " has not completed") + " yet");
		}
	}

	/**
	 * @param dryRun   true only for the offline dry run, whose endpoint must be
	 *                 a loopback server; otherwise {@value #OPENAI_BASE_URL}
	 * @param used     the ledger's totals before this run
	 * @param view     the ledger's attempts per model
	 * @param progress what the runner recorded so far
	 * @param planned  requests this run will send (cached ones excluded)
	 * @throws IllegalStateException listing every setting outside the protocol
	 */
	static void check(LiveEvaluationConfig config, Step step, boolean dryRun, LedgerBudgetGuard.Totals used,
			LedgerView view, Batch5cProgress.State progress, long planned) {
		List<String> problems = new ArrayList<>();
		expect(problems, config, PROPERTY, NAME);
		Design design;
		try {
			design = Design.of(config.property(DESIGN));
		} catch (IllegalArgumentException e) {
			problems.add(e.getMessage());
			refuseIf(problems);
			return;
		}
		if (!allowed(design, step)) {
			problems.add("the " + design.id + " design has no " + step.id + " step");
		}
		if (design == Design.FALLBACK && view.attemptsByModel().getOrDefault(MINI, 0L) > 0) {
			problems.add("the fallback design applies only if chosen before P1, and the ledger already holds "
					+ MINI + " attempts: use full-cd-dropped");
		}
		expect(problems, config, "chat.api.model", step.model);
		String baseUrl = config.property("chat.api.base-url");
		if (dryRun ? !LOOPBACK.matcher(baseUrl).matches() : !OPENAI_BASE_URL.equals(baseUrl)) {
			problems.add("chat.api.base-url must be " + (dryRun ? "a loopback test server" : OPENAI_BASE_URL));
		}
		expect(problems, config, "ai.budget.allowed-base-urls", baseUrl);
		if (!config.property("embedding.api.base-url").isEmpty() || !config.property("embedding.api.model").isEmpty()) {
			problems.add("Batch 5C sends no embedding requests: remove embedding.api.*");
		}
		if (!config.property("analysis.prompt-version").isEmpty()) {
			problems.add("remove analysis.prompt-version: each step sets its own prompt version");
		}
		expect(problems, config, "analysis.response-format", GroundedAnalysisGenerator.JSON_SCHEMA);
		// Arms C and D run only with the request shape of arms A and B (plan section 6.2), so every step uses
		// the developer role. If P1 shows that gpt-4o-mini refuses it, arms C and D are dropped.
		expect(problems, config, "chat.api.instruction-role", "developer");
		if (LUNA.equals(step.model)) {
			expect(problems, config, "chat.api.reasoning-effort", "none");
		} else {
			if (!config.property("chat.api.reasoning-effort").isEmpty()) {
				problems.add("chat.api.reasoning-effort must not be set for " + MINI + " (not a reasoning model)");
			}
		}
		expect(problems, config, "chat.api.max-output-tokens", String.valueOf(OUTPUT_CAP));
		expect(problems, config, "chat.api.max-input-tokens", String.valueOf(MAX_INPUT_TOKENS_PER_REQUEST));
		expectOrDefault(problems, config, "chat.api.output-token-parameter", "max_completion_tokens");
		expectOrDefault(problems, config, "ai.provider.max-attempts", "1");
		atMost(problems, config, "ai.budget.max-total-requests", design.maxRequests);
		atMost(problems, config, "ai.budget.max-chat-requests", design.maxRequests);
		expect(problems, config, "ai.budget.max-embedding-requests", "0");
		expect(problems, config, "ai.budget.max-embedding-input-tokens", "0");
		atMost(problems, config, "ai.budget.max-chat-input-tokens", design.maxInputTokens);
		atMost(problems, config, "ai.budget.max-chat-output-tokens", design.maxOutputTokens);
		BigDecimal cost = decimal(config.property("ai.budget.max-cost-usd"));
		if (cost == null || cost.signum() <= 0 || cost.compareTo(design.maxCostUsd) > 0) {
			problems.add("ai.budget.max-cost-usd must be positive and at most " + design.maxCostUsd);
		}
		Set<String> priced = new TreeSet<>(Arrays.stream(config.property("ai.budget.priced-models").split(","))
				.map(String::strip).filter(s -> !s.isEmpty()).toList());
		if (!priced.equals(new TreeSet<>(design.models()))) {
			problems.add("ai.budget.priced-models must be exactly " + new TreeSet<>(design.models()));
		}
		for (String model : design.models()) {
			samePrice(problems, config, "ai.budget.price." + model + ".input-usd-per-million", PRICES.get(model)[0]);
			samePrice(problems, config, "ai.budget.price." + model + ".output-usd-per-million", PRICES.get(model)[1]);
		}
		locations(problems, config);
		int reruns = wholeNumber(problems, config, APPROVED_RERUNS, MAX_SPARES);
		int reconciled = wholeNumber(problems, config, UNSETTLED_RECONCILED, Integer.MAX_VALUE);
		if (step == Step.P1_LUNA && progress.isEmpty() && used.totalRequests() != 0) {
			problems.add("P1 starts the batch and needs a new, empty ledger (this one already has "
					+ used.totalRequests() + " attempts); a ledger is never reset");
		}
		if (progress.requests() > used.totalRequests()) {
			problems.add("the progress record shows more requests than the ledger: they do not belong together");
		}
		if (reruns > progress.rerunAllowance()) {
			problems.add(APPROVED_RERUNS + " is " + reruns + ", but the recorded temporary errors allow "
					+ progress.rerunAllowance() + ": a spare request may follow only a recorded temporary error "
					+ "(plan section 10)");
		}
		if (used.embeddingRequests() != 0) {
			problems.add("the ledger holds embedding requests: it is not a Batch 5C ledger");
		}
		if (used.unsettledRequests() != reconciled) {
			problems.add("the ledger holds " + used.unsettledRequests() + " unsettled attempts and "
					+ UNSETTLED_RECONCILED + " is " + reconciled + ": reconcile them against the dashboard first");
		}
		long ceiling = ceiling(design, step, reruns);
		if (planned > 0 && used.totalRequests() + planned > ceiling) {
			problems.add("the ledger holds " + used.totalRequests() + " attempts and this step plans " + planned
					+ " more; at most " + ceiling + " are allowed by the end of the " + step.id + " step");
		}
		refuseIf(problems);
	}

	private static void refuseIf(List<String> problems) {
		if (!problems.isEmpty()) {
			throw new IllegalStateException("Batch 5C protocol refuses to start; nothing was sent: "
					+ String.join("; ", problems));
		}
	}

	private static void expect(List<String> problems, LiveEvaluationConfig config, String key, String expected) {
		if (!expected.equals(config.property(key))) {
			problems.add(key + " must be " + expected);
		}
	}

	private static void expectOrDefault(List<String> problems, LiveEvaluationConfig config, String key,
			String expected) {
		String value = config.property(key);
		if (!value.isEmpty() && !expected.equals(value)) {
			problems.add(key + " must be " + expected);
		}
	}

	private static void atMost(List<String> problems, LiveEvaluationConfig config, String key, long max) {
		try {
			long value = Long.parseLong(config.property(key));
			if (value < 0 || value > max) {
				problems.add(key + " must be at most " + max);
			}
		} catch (NumberFormatException e) {
			problems.add(key + " must be a whole number at most " + max);
		}
	}

	/** An optional whole number, 0 when absent. */
	private static int wholeNumber(List<String> problems, LiveEvaluationConfig config, String key, int max) {
		String value = config.property(key);
		if (value.isEmpty()) {
			return 0;
		}
		try {
			int n = Integer.parseInt(value);
			if (n < 0 || n > max) {
				problems.add(key + " must be between 0 and " + max);
			}
			return n;
		} catch (NumberFormatException e) {
			problems.add(key + " must be a whole number");
			return 0;
		}
	}

	private static void samePrice(List<String> problems, LiveEvaluationConfig config, String key, BigDecimal price) {
		BigDecimal value = decimal(config.property(key));
		if (value == null || value.compareTo(price) != 0) {
			problems.add(key + " must be " + price.toPlainString() + " (the verified price)");
		}
	}

	private static BigDecimal decimal(String value) {
		try {
			return new BigDecimal(value);
		} catch (NumberFormatException e) {
			return null;
		}
	}

}
