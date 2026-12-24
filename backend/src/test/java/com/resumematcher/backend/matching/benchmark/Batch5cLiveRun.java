package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.ai.LedgerBudgetGuard;
import com.resumematcher.backend.ai.ProviderBudgetGuard;
import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.analysis.AnalysisUnavailableException;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;
import com.resumematcher.backend.analysis.OpenAiChatClient;
import com.resumematcher.backend.matching.benchmark.Batch5cHeldout.Freeze;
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
 * sending anything or reading the key. Before the key is read, the private
 * directories are created owner-only and checked, the planned requests are
 * counted (cached replies excluded), and the configuration, the ledger, the
 * frozen prompt and the held-out manifest are checked against the protocol;
 * any difference stops the run with nothing sent. Reports, which hold model
 * output, go only to the private report directory. Every live step needs the
 * owner's separate approval; this class does not give it.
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
			System.out.println(checkOnly(Path.of(configPath), Step.of(step), root, false, freeze));
			return;
		}
		Path report = execute(Path.of(configPath), Step.of(step), root, false, freeze);
		System.out.println("Batch 5C " + step + ": private report written to " + report);
	}

	/** Everything a step needs, checked, before the key is read. */
	private record Prepared(LiveEvaluationConfig config, LedgerBudgetGuard ledger, LedgerBudgetGuard.Totals used,
			Batch5cProtocol.LedgerView view, GroundedAnalysisGenerator generator, Client client,
			Batch5cAnalysisEvaluator analysis, LiveSecuritySuiteEvaluator security, long planned, long ceiling,
			List<Batch5cCaseImporter.LeakHit> leaks) {
	}

	/**
	 * Plans the step and checks it as a real run would, then stops: nothing
	 * is sent and the key file is never read.
	 */
	static String checkOnly(Path configFile, Step step, Path repositoryRoot, boolean dryRun, Freeze freeze)
			throws IOException {
		Prepared p = prepare(configFile, step, repositoryRoot, dryRun, freeze);
		StringBuilder out = new StringBuilder("Batch 5C " + step.id + ": the configuration matches the protocol ("
				+ p.config().property(Batch5cProtocol.DESIGN) + " design). Would send at most " + p.planned()
				+ " requests (ledger now holds " + p.used().totalRequests() + "; at most " + p.ceiling()
				+ " by the end of this step). Prompt " + step.promptVersion + " SHA-256 "
				+ AnalysisTestSupport.systemPromptSha256(step.promptVersion) + ".");
		if (p.leaks() != null) {
			out.append(" Leak check: ").append(hits(p.leaks())).append(" shared ").append(Batch5cProtocol.LEAK_WORDS)
					.append("-word sequences, reviewed by the owner.");
		}
		return out.append(" Nothing was sent and the key file was not read.").toString();
	}

	private static Prepared prepare(Path configFile, Step step, Path repositoryRoot, boolean dryRun, Freeze freeze)
			throws IOException {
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
		GroundedAnalysisGenerator generator = AnalysisTestSupport.generator(null, GroundedAnalysisGenerator.JSON_SCHEMA,
				step.promptVersion);
		String providerKind = dryRun ? LiveAnalysisEvaluator.TEST_DOUBLE
				: LiveAnalysisEvaluator.LIVE + ":" + config.chatModel();
		Client client = new Client(config, guard);
		Batch5cAnalysisEvaluator analysis = null;
		LiveSecuritySuiteEvaluator security = null;
		List<Batch5cCaseImporter.LeakHit> leaks = null;
		long planned;
		switch (step.phase) {
			case P1 -> planned = step.requests;
			case P2 -> {
				analysis = evaluator(config, generator, client, developmentCases(config.repositoryRoot()), step,
						providerKind);
				planned = analysis.plannedReservation().requests();
			}
			case P3 -> {
				Batch5cHeldout.requireFrozenV3(freeze);
				List<Batch5cCase> heldout = Batch5cHeldout.verifiedCases(freeze);
				leaks = Batch5cHeldout.leakCheck(heldout, developmentCases(config.repositoryRoot()));
				String reviewed = config.property(Batch5cProtocol.LEAK_HITS_REVIEWED);
				if (!String.valueOf(hits(leaks)).equals(reviewed.isEmpty() ? "0" : reviewed)) {
					throw new IllegalStateException("Batch 5C refuses: the leak check found " + hits(leaks)
							+ " shared " + Batch5cProtocol.LEAK_WORDS + "-word sequences " + leaks + " and "
							+ Batch5cProtocol.LEAK_HITS_REVIEWED + " does not record the owner's review of them; "
							+ "nothing was sent");
				}
				analysis = evaluator(config, generator, client, heldout, step, providerKind);
				planned = analysis.plannedReservation().requests();
			}
			case P4 -> {
				Batch5cHeldout.requireFrozenV3(freeze);
				security = new LiveSecuritySuiteEvaluator(LiveSecuritySuiteEvaluator.cases(), generator,
						client::complete, config.cacheDir().resolve(step.id), config.chatModel(),
						config.analysisResponseFormat(), config.chatMaxInputTokens(), config.chatMaxOutputTokens(),
						providerKind, config.chatSettings());
				planned = security.plannedReservation().requests();
			}
			default -> throw new IllegalStateException("unknown phase");
		}
		Batch5cProtocol.check(config, step, dryRun, used, view, planned);
		long ceiling = Batch5cProtocol.ceiling(Batch5cProtocol.Design.of(config.property(Batch5cProtocol.DESIGN)),
				step, approvedReruns(config));
		return new Prepared(config, ledger, used, view, generator, client, analysis, security, planned, ceiling, leaks);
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

	/**
	 * @param dryRun only for the offline dry run against a loopback server
	 * @param freeze {@link Freeze#committed} for a live run; a dry run may use a test freeze
	 * @return the private report written
	 */
	static Path execute(Path configFile, Step step, Path repositoryRoot, boolean dryRun, Freeze freeze)
			throws IOException {
		Instant started = Instant.now();
		Prepared p = prepare(configFile, step, repositoryRoot, dryRun, freeze);
		LiveEvaluationConfig config = p.config();
		LedgerBudgetGuard.Limits limits = p.ledger().limits();
		LedgerBudgetGuard.Totals used = p.used();
		LiveAnalysisEvaluator.Budget remaining = new LiveAnalysisEvaluator.Budget(
				Math.min(Math.min(limits.maxChatRequests() - used.chatRequests(),
						limits.maxTotalRequests() - used.totalRequests()), p.ceiling() - used.totalRequests()),
				limits.maxChatInputTokens() - used.chatInputTokens(),
				limits.maxChatOutputTokens() - used.chatOutputTokens());

		CallTimer timer = new CallTimer();
		p.client().open(timer);
		ObjectNode result = switch (step.phase) {
			case P1 -> LiveSchemaCheck.run(p.client().minimal(), p.client()::complete, p.generator(),
					config.chatMaxInputTokens());
			case P2, P3 -> p.analysis().run(remaining);
			case P4 -> p.security().run(remaining);
		};
		LedgerBudgetGuard.Totals after = p.ledger().totals();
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
				.put("promptVersion", step.promptVersion)
				.put("promptSha256", AnalysisTestSupport.systemPromptSha256(step.promptVersion))
				.put("v2PromptSha256", AnalysisTestSupport.systemPromptSha256(GroundedAnalysisGenerator.PROMPT_V2))
				.put("frozenV3Sha256", freeze.v3Sha256())
				.put("startedAt", started.toString()).put("finishedAt", Instant.now().toString())
				.put("plannedRequests", p.planned()).put("ceilingAfterStep", p.ceiling());
		report.set("requests", p.client().requests());
		report.set("result", result);
		report.set("latency", timer.summary());
		report.set("ledgerTotalsBeforeRun", MAPPER.valueToTree(used));
		report.set("ledgerTotalsAfterRun", MAPPER.valueToTree(after));
		report.set("ledgerAttemptsBeforeRun", MAPPER.valueToTree(p.view()));
		report.set("ledgerAttemptsAfterRun", MAPPER.valueToTree(Batch5cProtocol.view(
				Path.of(config.property("ai.budget.ledger-path")))));
		report.set("ledgerLimits", MAPPER.valueToTree(limits));
		if (p.leaks() != null) {
			report.set("leakCheck", MAPPER.valueToTree(p.leaks()));
		}
		if (after.unsettledRequests() > used.unsettledRequests()) {
			report.put("stop", "The ledger holds an unsettled attempt: reconcile it against the dashboard before "
					+ "any further step (plan section 10).");
		}
		report.put("ledgerNote", "Every attempt stays in the ledger, including failed and refused ones; the "
				+ "ledger is never reset (plan section 8).");
		report.put("approval", "Each live phase needs the owner's separate approval with its cap (plan section 12).");
		String stem = "batch5c-" + step.id + "-" + STAMP.format(Instant.now());
		return PrivateFiles.writeNewNumbered(PrivateFiles.directory(config.reportDir()), stem,
				(MAPPER.writeValueAsString(report) + "\n").getBytes(StandardCharsets.UTF_8));
	}

	private static int approvedReruns(LiveEvaluationConfig config) {
		String value = config.property(Batch5cProtocol.APPROVED_RERUNS);
		return value.isEmpty() ? 0 : Integer.parseInt(value);
	}

	private static int hits(List<Batch5cCaseImporter.LeakHit> leaks) {
		return leaks.stream().mapToInt(Batch5cCaseImporter.LeakHit::count).sum();
	}

	/** Reads the key only when opened, after every check; records each request's returned metadata (R4). */
	private static final class Client {
		private final LiveEvaluationConfig config;
		private final ProviderBudgetGuard guard;
		private final OpenAiMetrics metrics = new OpenAiMetrics(new SimpleMeterRegistry());
		private final ArrayNode requests = MAPPER.createArrayNode();
		private OpenAiChatClient chat;
		private OpenAiChatClient minimal;
		private CallTimer timer;

		Client(LiveEvaluationConfig config, ProviderBudgetGuard guard) {
			this.config = config;
			this.guard = guard;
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
				throw e;
			}
		}

		ArrayNode requests() {
			return requests;
		}
	}

}
