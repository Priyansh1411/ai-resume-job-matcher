package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.ai.BudgetExceededException;
import com.resumematcher.backend.ai.LedgerBudgetGuard;
import com.resumematcher.backend.ai.ProviderBudgetGuard;
import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.analysis.AnalysisUnavailableException;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;
import com.resumematcher.backend.analysis.OpenAiChatClient;
import com.resumematcher.backend.matching.benchmark.Batch5cHeldout.Freeze;
import com.resumematcher.backend.matching.benchmark.Batch5cProtocol.Design;
import com.resumematcher.backend.matching.benchmark.Batch5cProtocol.Phase;
import com.resumematcher.backend.matching.benchmark.Batch5cProtocol.Step;
import com.resumematcher.backend.observability.OpenAiMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * The Batch 5C live (paid) run, one step at a time, as docs/batch5c-plan.md
 * describes. Its name keeps it out of every ordinary test run, and without
 * both system properties it does nothing:
 *
 * <pre>
 * ./mvnw test -Dtest=Batch5cLiveRun -Drjm.live.config=/absolute/path/live.properties -Drjm.live.step=p1-schema-luna
 * </pre>
 *
 * <p>Add {@code -Drjm.live.check-only=true} to plan and check a step without
 * sending anything or reading the key. Before the key is read:
 * <ul>
 * <li>the private directories are created owner-only and checked;</li>
 * <li>the planned requests are counted, cached replies excluded;</li>
 * <li>the configuration, the ledger, the commitments, the frozen prompt and
 * the order of the phases are checked against the protocol.</li>
 * </ul>
 * A live run refuses on any problem, with nothing sent. Check-only mode
 * refuses on a configuration or ledger problem, and lists what must still
 * happen before the step may run (an earlier phase, the held-out commitment,
 * the freeze), so every phase can be checked in advance (P0). Reports, which
 * hold model output, go only to the private report directory. Every live
 * step needs the owner's separate approval; this class does not give it.
 */
class Batch5cLiveRun {

	private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
	private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
			.withZone(ZoneOffset.UTC);
	static final Path DEVELOPMENT_CASES = Path.of("backend/src/test/resources/analysis-5c/dev");

	@Test
	void run() throws IOException {
		String configPath = System.getProperty("rjm.live.config", "");
		String step = System.getProperty("rjm.live.step", "");
		Assumptions.assumeTrue(!configPath.isBlank() && !step.isBlank(),
				"Batch 5C runs only with -Drjm.live.config=<absolute path> and -Drjm.live.step=<step>");
		Path root = Path.of("..").toAbsolutePath().normalize();
		Freeze freeze = Freeze.committed(root);
		if ("true".equals(System.getProperty("rjm.live.check-only"))) {
			System.out.println(checkOnly(Path.of(configPath), Step.of(step), root, false, freeze, Clock.systemUTC()));
			return;
		}
		Path report = execute(Path.of(configPath), Step.of(step), root, false, freeze, Clock.systemUTC());
		System.out.println("Batch 5C " + step + ": private report written to " + report);
	}

	/** Everything a step needs, checked, before the key is read. */
	private record Prepared(LiveEvaluationConfig config, LedgerBudgetGuard ledger, LedgerBudgetGuard.Totals used,
			Batch5cProtocol.LedgerView view, Batch5cProgress.State progress, GroundedAnalysisGenerator generator,
			Client client, Batch5cAnalysisEvaluator analysis, LiveSecuritySuiteEvaluator security, long planned,
			long ceiling, List<Batch5cCaseImporter.LeakHit> leaks, List<String> pending, String promptSha256) {
	}

	/**
	 * Plans the step and checks it as a real run would, then stops: nothing
	 * is sent and the key file is never read.
	 */
	static String checkOnly(Path configFile, Step step, Path repositoryRoot, boolean dryRun, Freeze freeze,
			Clock clock) throws IOException {
		Prepared p = prepare(configFile, step, repositoryRoot, dryRun, freeze, clock);
		StringBuilder out = new StringBuilder("Batch 5C " + step.id + ": the configuration matches the protocol ("
				+ p.config().property(Batch5cProtocol.DESIGN) + " design). Would send at most " + p.planned()
				+ " requests (ledger now holds " + p.used().totalRequests() + "; at most " + p.ceiling()
				+ " by the end of this step). Prompt " + step.promptVersion + " SHA-256 " + p.promptSha256() + ".");
		if (p.leaks() != null) {
			out.append(" Leak check: ").append(hits(p.leaks())).append(" shared ").append(Batch5cProtocol.LEAK_WORDS)
					.append("-word sequences.");
		}
		if (p.pending().isEmpty()) {
			out.append(" READY: nothing else must happen first.");
		} else {
			out.append(" NOT RUNNABLE YET: ").append(String.join("; ", p.pending())).append('.');
		}
		return out.append(" Nothing was sent and the key file was not read.").toString();
	}

	private static Prepared prepare(Path configFile, Step step, Path repositoryRoot, boolean dryRun, Freeze freeze,
			Clock clock) throws IOException {
		LiveEvaluationConfig config = LiveEvaluationConfig.loadForAnalysis(configFile, repositoryRoot);
		if (!Batch5cProtocol.applies(config)) {
			throw new IllegalStateException("A Batch 5C run needs " + Batch5cProtocol.PROPERTY + "="
					+ Batch5cProtocol.NAME + "; nothing was sent");
		}
		Batch5cProtocol.checkLocations(config);
		if (!dryRun && !freeze.equals(Freeze.committed(config.repositoryRoot()))) {
			throw new IllegalStateException("A live Batch 5C run uses only the committed freeze; nothing was sent");
		}
		// R5: the private directories exist owner-only before the ledger or a cache file is created.
		Path ledgerPath = Path.of(config.property("ai.budget.ledger-path"));
		List<Path> privateDirs = List.of(ledgerPath.getParent(), config.cacheDir(), config.reportDir());
		for (Path dir : privateDirs) {
			PrivateFiles.directory(dir);
		}
		List<String> exposed = new ArrayList<>();
		for (Path dir : privateDirs) {
			PrivateFiles.problems(dir).forEach(problem -> exposed.add(dir.getFileName() + "/" + problem));
		}
		if (!exposed.isEmpty()) {
			throw new IllegalStateException("Batch 5C refuses: private files are accessible to others or are links "
					+ exposed + "; nothing was sent");
		}
		ProviderBudgetGuard guard = config.budgetGuard();
		if (!(guard instanceof LedgerBudgetGuard ledger)) {
			throw new IllegalStateException("A Batch 5C run needs the ledger budget guard");
		}
		LedgerBudgetGuard.Totals used = ledger.totals();
		Batch5cProtocol.LedgerView view = Batch5cProtocol.view(ledgerPath);
		Batch5cProgress.State progress = Batch5cProgress.load(config.reportDir());
		GroundedAnalysisGenerator generator = AnalysisTestSupport.generator(null, GroundedAnalysisGenerator.JSON_SCHEMA,
				step.promptVersion);
		String providerKind = dryRun ? LiveAnalysisEvaluator.TEST_DOUBLE
				: LiveAnalysisEvaluator.LIVE + ":" + config.chatModel();
		List<String> pending = new ArrayList<>();
		Batch5cAnalysisEvaluator analysis = null;
		LiveSecuritySuiteEvaluator security = null;
		List<Batch5cCaseImporter.LeakHit> leaks = null;
		Client client = new Client(config, guard);
		long planned;
		switch (step.phase) {
			case P1 -> planned = step.requests;
			case P2 -> {
				// The held-out commitment before any tuning request: the committed records only (plan 5.3).
				pending.addAll(Batch5cHeldout.verifyCommitment(freeze));
				pendingIf(pending, () -> Batch5cHeldout.requireNotFrozen(freeze));
				analysis = evaluator(config, generator, client, developmentCases(config.repositoryRoot()), step,
						providerKind);
				planned = analysis.plannedReservation().requests();
			}
			case P3 -> {
				planned = step.requests;
				// Nothing in the held-out folder is read before the freeze is in place.
				if (pendingIf(pending, () -> Batch5cHeldout.requireFrozenV3(freeze))) {
					List<Batch5cCase> heldout = null;
					try {
						heldout = Batch5cHeldout.verifiedCases(freeze);
					} catch (IllegalStateException e) {
						pending.add(e.getMessage());
					}
					if (heldout != null) {
						leaks = Batch5cHeldout.leakCheck(heldout, developmentCases(config.repositoryRoot()));
						String reviewed = config.property(Batch5cProtocol.LEAK_HITS_REVIEWED);
						if (!String.valueOf(hits(leaks)).equals(reviewed.isEmpty() ? "0" : reviewed)) {
							pending.add("the leak check found " + hits(leaks) + " shared " + Batch5cProtocol.LEAK_WORDS
									+ "-word sequences " + leaks + " and " + Batch5cProtocol.LEAK_HITS_REVIEWED
									+ " does not record the owner's review of them");
						}
						analysis = evaluator(config, generator, client, heldout, step, providerKind);
						planned = analysis.plannedReservation().requests();
					}
				}
			}
			case P4 -> {
				pendingIf(pending, () -> Batch5cHeldout.requireFrozenV3(freeze));
				security = new LiveSecuritySuiteEvaluator(LiveSecuritySuiteEvaluator.cases(), generator,
						client::complete, config.cacheDir().resolve(step.id), config.chatModel(),
						config.analysisResponseFormat(), config.chatMaxInputTokens(), config.chatMaxOutputTokens(),
						providerKind, config.chatSettings(), true);
				planned = security.plannedReservation().requests();
			}
			default -> throw new IllegalStateException("unknown phase");
		}
		Design design = null;
		try {
			design = Design.of(config.property(Batch5cProtocol.DESIGN));
		} catch (IllegalArgumentException e) {
			// The protocol check below names the setting.
		}
		if (design != null) {
			String v3Sha256 = AnalysisTestSupport.systemPromptSha256(GroundedAnalysisGenerator.PROMPT_V3);
			LocalDate today = LocalDate.ofInstant(clock.instant(), ZoneOffset.UTC);
			pending.addAll(Batch5cProtocol.sequence(design, step, progress, v3Sha256, today));
			if (step.phase == Phase.P3 && freeze.v3Sha256() != null) {
				// The mandatory freeze checkpoint (plan section 10, protocol section 5).
				pending.addAll(Batch5cProtocol.freezeCheckpoint(design, freeze.v3FrozenOn(),
						config.property(Batch5cProtocol.FREEZE_DATE_VERIFIED), today));
			}
		}
		try {
			Batch5cProtocol.check(config, step, dryRun, used, view, progress, planned);
		} catch (IllegalStateException e) {
			if (pending.isEmpty()) {
				throw e;
			}
			throw new IllegalStateException(e.getMessage() + ". Also not runnable yet: " + String.join("; ", pending), e);
		}
		long ceiling = Batch5cProtocol.ceiling(design, step, approvedReruns(config));
		client.limit(ceiling - used.totalRequests());
		return new Prepared(config, ledger, used, view, progress, generator, client, analysis, security, planned,
				ceiling, leaks, List.copyOf(pending), AnalysisTestSupport.systemPromptSha256(step.promptVersion));
	}

	private interface Check {
		void run();
	}

	/** Runs a check; a refusal becomes a pending condition. True when it passed. */
	private static boolean pendingIf(List<String> pending, Check check) {
		try {
			check.run();
			return true;
		} catch (IllegalStateException e) {
			pending.add(e.getMessage().replaceFirst("^Batch 5C refuses: ", "").replaceFirst("; nothing was sent$", ""));
			return false;
		}
	}

	/** The development set, which must import without errors. */
	static List<Batch5cCase> developmentCases(Path repositoryRoot) throws IOException {
		Batch5cCaseImporter.Result result = new Batch5cCaseImporter()
				.importDirectory(repositoryRoot.resolve(DEVELOPMENT_CASES), Batch5cCaseImporter.Kind.DEVELOPMENT);
		if (!result.ok() || result.cases().size() != Batch5cProtocol.DEVELOPMENT_CASES) {
			throw new IllegalStateException("Batch 5C refuses: the development set does not import cleanly "
					+ result.errors() + "; nothing was sent");
		}
		return result.cases();
	}

	private static Batch5cAnalysisEvaluator evaluator(LiveEvaluationConfig config, GroundedAnalysisGenerator generator,
			Client client, List<Batch5cCase> cases, Step step, String providerKind) {
		return new Batch5cAnalysisEvaluator(cases, generator, client::complete, config.cacheDir().resolve(step.id),
				config.chatModel(), config.analysisResponseFormat(), config.chatMaxInputTokens(),
				config.chatMaxOutputTokens(), providerKind, config.chatSettings(), step.arm, step.candidate());
	}

	static Path execute(Path configFile, Step step, Path repositoryRoot, boolean dryRun, Freeze freeze)
			throws IOException {
		return execute(configFile, step, repositoryRoot, dryRun, freeze, Clock.systemUTC());
	}

	/**
	 * @param dryRun only for the offline dry run against a loopback server
	 * @param freeze {@link Freeze#committed} for a live run; a dry run may use a test freeze
	 * @return the private report written
	 */
	static Path execute(Path configFile, Step step, Path repositoryRoot, boolean dryRun, Freeze freeze, Clock clock)
			throws IOException {
		Instant started = clock.instant();
		Prepared p = prepare(configFile, step, repositoryRoot, dryRun, freeze, clock);
		if (!p.pending().isEmpty()) {
			throw new IllegalStateException("Batch 5C refuses to start " + step.id + "; nothing was sent: "
					+ String.join("; ", p.pending()));
		}
		LiveEvaluationConfig config = p.config();
		Path reportDir = config.reportDir();
		LedgerBudgetGuard.Limits limits = p.ledger().limits();
		LedgerBudgetGuard.Totals used = p.used();
		LiveAnalysisEvaluator.Budget remaining = new LiveAnalysisEvaluator.Budget(
				Math.min(Math.min(limits.maxChatRequests() - used.chatRequests(),
						limits.maxTotalRequests() - used.totalRequests()), p.ceiling() - used.totalRequests()),
				limits.maxChatInputTokens() - used.chatInputTokens(),
				limits.maxChatOutputTokens() - used.chatOutputTokens());
		Batch5cProgress.State progress = p.progress();
		CallTimer timer = new CallTimer();
		p.client().open(timer);
		ObjectNode result = null;
		try {
			if (step.phase == Phase.P2 && p.planned() > 0) {
				// The round is recorded before its first request, so a run that stops midway still counts.
				progress = progress.withRound(p.promptSha256(), clock.instant().toString());
				Batch5cProgress.save(reportDir, progress);
			}
			result = switch (step.phase) {
				case P1 -> LiveSchemaCheck.run(p.client().minimal(), p.client()::complete, p.generator(),
						config.chatMaxInputTokens());
				case P2, P3 -> p.analysis().run(remaining);
				case P4 -> p.security().run(remaining);
			};
		} finally {
			// Recorded even if the run fails, so every temporary error and request is accounted for. The
			// ledger, not the client, says how many were sent: a request the guard refused was never sent.
			int sent = (int) (p.ledger().totals().totalRequests() - used.totalRequests());
			int transientErrors = p.client().transientErrors();
			boolean complete = result != null && complete(step, result);
			Boolean pass = step.phase == Phase.P1 ? (result != null && result.path("pass").asBoolean(false)) : null;
			Batch5cProgress.save(reportDir, progress.withOutcome(step, sent, transientErrors, complete, pass,
					stopReason(step, result, complete, p.client()), config.chatInstructionRole(),
					config.property(Batch5cProtocol.DESIGN), clock.instant().toString()));
		}
		Batch5cProgress.State after = Batch5cProgress.load(reportDir);
		LedgerBudgetGuard.Totals ledgerAfter = p.ledger().totals();
		ObjectNode report = MAPPER.createObjectNode();
		report.put("protocol", Batch5cProtocol.NAME).put("design", config.property(Batch5cProtocol.DESIGN))
				.put("step", step.id).put("phase", step.phase.name()).put("arm", step.arm)
				.put("candidateArm", step.candidate()).put("dryRun", dryRun)
				.put("providerKind", dryRun ? LiveAnalysisEvaluator.TEST_DOUBLE
						: LiveAnalysisEvaluator.LIVE + ":" + config.chatModel())
				.put("model", config.chatModel()).put("reasoningEffort", config.chatReasoningEffort())
				.put("instructionRole", config.chatInstructionRole())
				.put("responseFormat", config.analysisResponseFormat())
				.put("maxOutputTokens", config.chatMaxOutputTokens()).put("maxInputTokens", config.chatMaxInputTokens())
				.put("promptVersion", step.promptVersion).put("promptSha256", p.promptSha256())
				.put("v2PromptSha256", AnalysisTestSupport.systemPromptSha256(GroundedAnalysisGenerator.PROMPT_V2))
				.put("frozenV3Sha256", freeze.v3Sha256()).put("heldoutManifestSha256", freeze.manifestSha256())
				.put("startedAt", started.toString()).put("finishedAt", clock.instant().toString())
				.put("plannedRequests", p.planned()).put("ceilingAfterStep", p.ceiling())
				.put("approvedReruns", approvedReruns(config));
		report.set("requests", p.client().requests());
		report.set("result", result);
		report.put("stepComplete", after.complete(step));
		report.set("progress", MAPPER.valueToTree(after));
		report.set("latency", timer.summary());
		report.set("ledgerTotalsBeforeRun", MAPPER.valueToTree(used));
		report.set("ledgerTotalsAfterRun", MAPPER.valueToTree(ledgerAfter));
		report.set("ledgerAttemptsBeforeRun", MAPPER.valueToTree(p.view()));
		report.set("ledgerAttemptsAfterRun", MAPPER.valueToTree(Batch5cProtocol.view(
				Path.of(config.property("ai.budget.ledger-path")))));
		report.set("ledgerLimits", MAPPER.valueToTree(limits));
		if (p.leaks() != null) {
			report.set("leakCheck", MAPPER.valueToTree(p.leaks()));
		}
		if (ledgerAfter.unsettledRequests() > used.unsettledRequests()) {
			report.put("stop", "The ledger holds an unsettled attempt: reconcile it against the dashboard before "
					+ "any further step (plan section 10).");
		}
		report.put("ledgerNote", "Every attempt stays in the ledger, including failed and refused ones; the "
				+ "ledger is never reset (plan section 8).");
		report.put("approval", "Each live phase needs the owner's separate approval with its cap (plan section 12).");
		String stem = "batch5c-" + step.id + "-" + STAMP.format(clock.instant());
		return PrivateFiles.writeNewNumbered(PrivateFiles.directory(reportDir), stem,
				(MAPPER.writeValueAsString(report) + "\n").getBytes(StandardCharsets.UTF_8));
	}

	/**
	 * Why this run ends the batch (plan section 10 and the Batch 5B stop
	 * rules), or null: it completed, or it ended only with temporary errors,
	 * which one approved rerun may complete.
	 */
	static String stopReason(Step step, JsonNode result, boolean complete, Client client) {
		if (result == null) {
			return "a runner failure";
		}
		if (result.has("refused")) {
			return "a refusal: the plan did not fit the remaining budget";
		}
		if (client.otherErrors() > 0 || "an error that is not transient".equals(result.path("stopped").asText())) {
			return "an error that is not transient";
		}
		if ("budget".equals(result.path("stopped").asText())) {
			return "the budget or the step's ceiling reached";
		}
		if (complete) {
			return null;
		}
		if (client.transientErrors() > 0) {
			return null;
		}
		return step.phase == Phase.P1 ? "a failed schema check" : "an incomplete run without a temporary error";
	}

	/** A reply for every case, none refused or stopped; P1: both checks passed. */
	static boolean complete(Step step, JsonNode result) {
		if (step.phase == Phase.P1) {
			return result.path("pass").asBoolean(false);
		}
		if (result.has("refused") || !result.path("stopped").isNull()) {
			return false;
		}
		JsonNode rows = result.path("perCase");
		if (!rows.isArray() || rows.size() != result.path("cases").asInt(-1)) {
			return false;
		}
		for (JsonNode row : rows) {
			if (row.path("providerError").asBoolean(false)) {
				return false;
			}
		}
		return true;
	}

	private static int approvedReruns(LiveEvaluationConfig config) {
		String value = config.property(Batch5cProtocol.APPROVED_RERUNS);
		return value.isEmpty() ? 0 : Integer.parseInt(value);
	}

	private static int hits(List<Batch5cCaseImporter.LeakHit> leaks) {
		return leaks.stream().mapToInt(Batch5cCaseImporter.LeakHit::count).sum();
	}

	/**
	 * Reads the key only when opened, after every check; records each
	 * request's returned metadata (R4); and refuses, without sending, any
	 * request beyond the step's ceiling.
	 */
	static final class Client {
		private final LiveEvaluationConfig config;
		private final ProviderBudgetGuard guard;
		private final OpenAiMetrics metrics = new OpenAiMetrics(new SimpleMeterRegistry());
		private final ArrayNode requests = MAPPER.createArrayNode();
		private OpenAiChatClient chat;
		private OpenAiChatClient minimal;
		private CallTimer timer;
		private long limit;
		private int transientErrors;
		private int otherErrors;

		Client(LiveEvaluationConfig config, ProviderBudgetGuard guard) {
			this.config = config;
			this.guard = guard;
		}

		void limit(long requests) {
			this.limit = requests;
		}

		void open(CallTimer timer) {
			String key = config.readKey();
			this.timer = timer;
			this.chat = build(key, config.chatMaxOutputTokens());
			this.minimal = build(key, Batch5cProtocol.MINIMAL_OUTPUT_CAP);
		}

		private OpenAiChatClient build(String key, int maxOutputTokens) {
			return new OpenAiChatClient(config.chatBaseUrl(), key, config.chatModel(),
					config.chatOutputTokenParameter(), config.chatReasoningEffort(), config.chatInstructionRole(),
					maxOutputTokens, config.chatMaxInputTokens(), 60, 65536, config.maxAttempts(), guard, metrics);
		}

		OpenAiChatClient.Completion complete(String system, String user, Map<String, Object> format) {
			return send(chat, "analysis", system, user, format);
		}

		LiveAnalysisEvaluator.Chat minimal() {
			return (system, user, format) -> send(minimal, "minimal", system, user, format);
		}

		private OpenAiChatClient.Completion send(OpenAiChatClient client, String kind, String system, String user,
				Map<String, Object> format) {
			if (client == null) {
				throw new IllegalStateException("No request may be sent before the protocol check");
			}
			if (requests.size() >= limit) {
				throw new AnalysisUnavailableException("The step's request ceiling is reached",
						new BudgetExceededException("the step's request ceiling is reached; nothing was sent"));
			}
			ObjectNode row = requests.addObject().put("n", requests.size()).put("kind", kind)
					.put("sentAt", Instant.now().toString());
			try {
				OpenAiChatClient.Completion completion = timer.time(() -> client.complete(system, user, format));
				row.put("returnedModel", Batch5cAnalysisEvaluator.orNotProvided(completion.returnedModel()))
						.put("systemFingerprint", Batch5cAnalysisEvaluator.orNotProvided(completion.systemFingerprint()))
						.put("reportedInputTokens", completion.inputTokens())
						.put("reportedOutputTokens", completion.outputTokens());
				return completion;
			} catch (AnalysisUnavailableException e) {
				row.put("error", e.getMessage());
				if (causedByBudget(e)) {
					row.put("sent", false);
					throw e;
				}
				boolean temporary = Batch5cAnalysisEvaluator.transientError(e.getMessage());
				row.put("transient", temporary);
				transientErrors += temporary ? 1 : 0;
				otherErrors += temporary ? 0 : 1;
				throw e;
			}
		}

		ArrayNode requests() {
			return requests;
		}

		private static boolean causedByBudget(Throwable e) {
			for (Throwable t = e; t != null; t = t.getCause()) {
				if (t instanceof BudgetExceededException) {
					return true;
				}
			}
			return false;
		}

		int otherErrors() {
			return otherErrors;
		}

		int transientErrors() {
			return transientErrors;
		}
	}

}
