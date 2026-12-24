package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.resumematcher.backend.ai.LedgerBudgetGuard;

/**
 * The Batch 5B limits as approved (docs/batch5b-protocol.md), checked by every
 * 5B tool before it sends anything. A run whose properties file says
 * {@code ai.live.protocol=batch5b} refuses to start, naming every setting that
 * differs; nothing is sent and no key is read. The limits are deliberately
 * exact: at most {@value #MAX_REQUESTS} paid requests in all, one attempt
 * each, and a ledger cost cap of USD 0.25. Changing any of them is a scope
 * change for the owner to approve, not a configuration detail.
 */
final class Batch5bProtocol {

	static final String PROPERTY = "ai.live.protocol";
	static final String NAME = "batch5b";
	static final String MODEL = "gpt-6-luna";
	static final String OPENAI_BASE_URL = "https://api.openai.com/v1";
	/** USD per 1M tokens, from OpenAI's pricing and model pages (checked 2026-12-23). */
	static final BigDecimal INPUT_USD_PER_MILLION = new BigDecimal("0.10");
	static final BigDecimal OUTPUT_USD_PER_MILLION = new BigDecimal("0.50");
	static final long MAX_REQUESTS = 68;
	static final BigDecimal MAX_COST_USD = new BigDecimal("0.25");
	static final long MAX_INPUT_TOKENS_PER_REQUEST = 8000;
	/** Output cap of the minimal strict-schema request in the schema check. */
	static final int MINIMAL_OUTPUT_CAP = 64;
	/** The output cap that goes with each allowed reasoning effort. */
	static final Map<String, Integer> OUTPUT_CAP = Map.of("none", 1000, "low", 4000);

	/**
	 * The runs, in order. {@code cumulative} is the most attempts the ledger
	 * may hold once the step is done, so a repeated or failed step can never
	 * use a later step's requests.
	 */
	enum Step {
		SCHEMA_CHECK("schema-check", 2, 2, Set.of("none")),
		ANALYSIS_NONE("analysis-none", 10, 12, Set.of("none")),
		ANALYSIS_LOW("analysis-low", 10, 22, Set.of("low")),
		SECURITY_SUITE("security-suite", 46, 68, Set.of("none", "low"));

		final String id;
		final int requests;
		final long cumulative;
		final Set<String> efforts;

		Step(String id, int requests, long cumulative, Set<String> efforts) {
			this.id = id;
			this.requests = requests;
			this.cumulative = cumulative;
			this.efforts = efforts;
		}

		static Step of(String id) {
			for (Step step : values()) {
				if (step.id.equals(id)) {
					return step;
				}
			}
			throw new IllegalArgumentException("Unknown Batch 5B step; use one of schema-check, analysis-none, "
					+ "analysis-low, security-suite");
		}
	}

	static final long STEP_ALLOWANCE_TOTAL = Step.SECURITY_SUITE.cumulative;
	static final long MAX_CHAT_INPUT_TOKENS = MAX_REQUESTS * MAX_INPUT_TOKENS_PER_REQUEST;
	/** Every planned request at its cap, the security suite at the larger (low) cap. */
	static final long MAX_CHAT_OUTPUT_TOKENS = MINIMAL_OUTPUT_CAP + OUTPUT_CAP.get("none")
			+ (long) Step.ANALYSIS_NONE.requests * OUTPUT_CAP.get("none")
			+ (long) Step.ANALYSIS_LOW.requests * OUTPUT_CAP.get("low")
			+ (long) Step.SECURITY_SUITE.requests * OUTPUT_CAP.get("low");

	/** A loopback endpoint: the only base URL an offline dry run may use. */
	static final java.util.regex.Pattern LOOPBACK = java.util.regex.Pattern.compile("http://127\\.0\\.0\\.1:\\d{1,5}/v1");

	private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
	private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
			.withZone(ZoneOffset.UTC);

	private Batch5bProtocol() {
	}

	static boolean applies(LiveEvaluationConfig config) {
		return !config.property(PROPERTY).isEmpty();
	}

	/**
	 * Checked before the ledger is opened, since opening it creates its file:
	 * the protocol name, and a ledger and report directory outside the
	 * repository.
	 */
	static void checkLocations(LiveEvaluationConfig config) {
		List<String> problems = new ArrayList<>();
		expect(problems, config, PROPERTY, NAME);
		locations(problems, config);
		if (!problems.isEmpty()) {
			throw new IllegalStateException("Batch 5B protocol refuses to start; nothing was sent: "
					+ String.join("; ", problems));
		}
	}

	private static void locations(List<String> problems, LiveEvaluationConfig config) {
		String ledger = config.property("ai.budget.ledger-path");
		if (ledger.isEmpty() || !Path.of(ledger).isAbsolute()
				|| Path.of(ledger).normalize().startsWith(config.repositoryRoot())) {
			problems.add("ai.budget.ledger-path must be an absolute path outside the repository");
		}
		try {
			config.reportDir();
		} catch (IllegalStateException e) {
			problems.add(e.getMessage());
		}
	}

	/**
	 * @param dryRun  true only for the offline dry run, whose endpoint must be
	 *                a loopback server; otherwise it must be {@value #OPENAI_BASE_URL}
	 * @param used    the ledger's totals before this run
	 * @param planned requests this run will send (cached ones excluded)
	 * @throws IllegalStateException listing every setting outside the protocol
	 */
	static void check(LiveEvaluationConfig config, Step step, boolean dryRun, LedgerBudgetGuard.Totals used,
			long planned) {
		List<String> problems = new ArrayList<>();
		expect(problems, config, PROPERTY, NAME);
		expect(problems, config, "chat.api.model", MODEL);
		String baseUrl = config.property("chat.api.base-url");
		if (dryRun ? !LOOPBACK.matcher(baseUrl).matches() : !OPENAI_BASE_URL.equals(baseUrl)) {
			problems.add("chat.api.base-url must be " + (dryRun ? "a loopback test server" : OPENAI_BASE_URL));
		}
		expect(problems, config, "ai.budget.allowed-base-urls", baseUrl);
		if (!config.property("embedding.api.base-url").isEmpty() || !config.property("embedding.api.model").isEmpty()) {
			problems.add("Batch 5B sends no embedding requests: remove embedding.api.*");
		}
		expect(problems, config, "analysis.response-format", "json_schema");
		expect(problems, config, "chat.api.instruction-role", "developer");
		String effort = config.property("chat.api.reasoning-effort");
		if (!step.efforts.contains(effort)) {
			problems.add("chat.api.reasoning-effort must be one of " + new java.util.TreeSet<>(step.efforts)
					+ " for the " + step.id + " step (it is never left to the model's default)");
		} else {
			expect(problems, config, "chat.api.max-output-tokens", String.valueOf(OUTPUT_CAP.get(effort)));
		}
		expect(problems, config, "chat.api.max-input-tokens", String.valueOf(MAX_INPUT_TOKENS_PER_REQUEST));
		expectOrDefault(problems, config, "chat.api.output-token-parameter", "max_completion_tokens");
		expectOrDefault(problems, config, "ai.provider.max-attempts", "1");
		atMost(problems, config, "ai.budget.max-total-requests", MAX_REQUESTS);
		atMost(problems, config, "ai.budget.max-chat-requests", MAX_REQUESTS);
		expect(problems, config, "ai.budget.max-embedding-requests", "0");
		expect(problems, config, "ai.budget.max-embedding-input-tokens", "0");
		atMost(problems, config, "ai.budget.max-chat-input-tokens", MAX_CHAT_INPUT_TOKENS);
		atMost(problems, config, "ai.budget.max-chat-output-tokens", MAX_CHAT_OUTPUT_TOKENS);
		BigDecimal cost = decimal(config.property("ai.budget.max-cost-usd"));
		if (cost == null || cost.signum() <= 0 || cost.compareTo(MAX_COST_USD) > 0) {
			problems.add("ai.budget.max-cost-usd must be positive and at most " + MAX_COST_USD);
		}
		expect(problems, config, "ai.budget.priced-models", MODEL);
		samePrice(problems, config, "ai.budget.price." + MODEL + ".input-usd-per-million", INPUT_USD_PER_MILLION);
		samePrice(problems, config, "ai.budget.price." + MODEL + ".output-usd-per-million", OUTPUT_USD_PER_MILLION);
		locations(problems, config);
		if (step == Step.SCHEMA_CHECK && used.totalRequests() != 0) {
			problems.add("the schema check starts the run and needs a new, empty ledger (this one already has "
					+ used.totalRequests() + " attempts)");
		}
		if (used.embeddingRequests() != 0) {
			problems.add("the ledger holds embedding requests: it is not a Batch 5B ledger");
		}
		if (planned > 0 && used.totalRequests() + planned > step.cumulative) {
			problems.add("the ledger holds " + used.totalRequests() + " attempts and this step plans " + planned
					+ " more; at most " + step.cumulative + " are allowed by the end of the " + step.id + " step");
		}
		if (!problems.isEmpty()) {
			throw new IllegalStateException("Batch 5B protocol refuses to start; nothing was sent: "
					+ String.join("; ", problems));
		}
	}

	/**
	 * Writes a private report ({@code <name>-<UTC time>.json}, owner-only) to
	 * the configured report directory and never over an existing file.
	 */
	static Path writePrivateReport(LiveEvaluationConfig config, String name, JsonNode report) throws IOException {
		Path dir = config.reportDir();
		Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
		String stem = name + "-" + STAMP.format(Instant.now());
		String content = MAPPER.writeValueAsString(report) + "\n";
		for (int n = 1; ; n++) {
			Path out = dir.resolve(stem + (n == 1 ? "" : "-" + n) + ".json");
			try {
				Files.writeString(out, content, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
			} catch (java.nio.file.FileAlreadyExistsException e) {
				continue;
			}
			Files.setPosixFilePermissions(out, PosixFilePermissions.fromString("rw-------"));
			return out;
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
