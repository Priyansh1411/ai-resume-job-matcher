package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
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
	/** Spare requests the owner has approved so far, for reruns of transient errors (0 to {@value #MAX_SPARES}). */
	static final String APPROVED_RERUNS = "ai.live.batch5c.approved-reruns";
	/** Unsettled ledger attempts the owner has reconciled against the dashboard. */
	static final String UNSETTLED_RECONCILED = "ai.live.batch5c.unsettled-reconciled";
	/** Leak-check hits the owner has reviewed (plan section 5.3, step 7). */
	static final String LEAK_HITS_REVIEWED = "ai.live.batch5c.leak-hits-reviewed";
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

	/**
	 * SHA-256 of the frozen {@code v3} system prompt template, committed at
	 * the end of P2 (plan section 5.3, step 5). Null until then, and every
	 * held-out request (P3) and the security suite (P4) are refused.
	 */
	static final String FROZEN_V3_SHA256 = null;
	/**
	 * SHA-256 of the committed {@code analysis-5c/heldout-5c.sha256}, the
	 * owner's manifest (plan section 5.3, step 2). Null until the owner sends
	 * it; P3 is refused until then.
	 */
	static final String HELDOUT_MANIFEST_SHA256 = null;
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
	 * @param dryRun  true only for the offline dry run, whose endpoint must be
	 *                a loopback server; otherwise {@value #OPENAI_BASE_URL}
	 * @param used    the ledger's totals before this run
	 * @param view    the ledger's attempts per model
	 * @param planned requests this run will send (cached ones excluded)
	 * @throws IllegalStateException listing every setting outside the protocol
	 */
	static void check(LiveEvaluationConfig config, Step step, boolean dryRun, LedgerBudgetGuard.Totals used,
			LedgerView view, long planned) {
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
		if (LUNA.equals(step.model)) {
			expect(problems, config, "chat.api.instruction-role", "developer");
			expect(problems, config, "chat.api.reasoning-effort", "none");
		} else {
			String role = config.property("chat.api.instruction-role");
			if (!Set.of("developer", "system").contains(role)) {
				problems.add("chat.api.instruction-role must be developer, or system if P1 showed " + MINI
						+ " refuses developer (a recorded difference)");
			}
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
		if (step == Step.P1_LUNA && used.totalRequests() != 0) {
			problems.add("P1 starts the batch and needs a new, empty ledger (this one already has "
					+ used.totalRequests() + " attempts); a ledger is never reset");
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
