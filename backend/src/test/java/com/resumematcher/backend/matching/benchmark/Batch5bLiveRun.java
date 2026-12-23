package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.nio.file.Path;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.ai.LedgerBudgetGuard;
import com.resumematcher.backend.ai.ProviderBudgetGuard;
import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;
import com.resumematcher.backend.analysis.OpenAiChatClient;
import com.resumematcher.backend.observability.OpenAiMetrics;
import com.resumematcher.backend.matching.benchmark.Batch5bProtocol.Step;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * The Batch 5B live (paid) run, one step at a time, exactly as
 * docs/batch5b-protocol.md describes. Its name keeps it out of every ordinary
 * test run, and without both system properties it does nothing:
 *
 * <pre>
 * ./mvnw test -Dtest=Batch5bLiveRun -Drjm.live.config=/absolute/path/live.properties -Drjm.live.step=schema-check
 * </pre>
 *
 * <p>Before the key is read, the planned requests are counted (cached replies
 * excluded) and the configuration and ledger are checked against the
 * protocol; any difference stops the run with nothing sent. Reports, which
 * hold model output, go only to the private report directory.
 */
class Batch5bLiveRun {

	@Test
	void run() throws IOException {
		String configPath = System.getProperty("rjm.live.config", "");
		String step = System.getProperty("rjm.live.step", "");
		Assumptions.assumeTrue(!configPath.isBlank() && !step.isBlank(),
				"Batch 5B runs only with -Drjm.live.config=<absolute path> and -Drjm.live.step=<step>");
		Path root = Path.of("..").toAbsolutePath().normalize();
		if ("true".equals(System.getProperty("rjm.live.check-only"))) {
			System.out.println(checkOnly(Path.of(configPath), Step.of(step), root));
			return;
		}
		Path report = execute(Path.of(configPath), Step.of(step), root, false);
		System.out.println("Batch 5B " + step + ": private report written to " + report);
	}

	/**
	 * Plans the step and checks it against the protocol, as a real run would,
	 * then stops: nothing is sent and the key file is never read.
	 */
	static String checkOnly(Path configFile, Step step, Path repositoryRoot) {
		LiveEvaluationConfig config = LiveEvaluationConfig.loadForAnalysis(configFile, repositoryRoot);
		if (!Batch5bProtocol.applies(config)) {
			throw new IllegalStateException("A Batch 5B run needs " + Batch5bProtocol.PROPERTY + "="
					+ Batch5bProtocol.NAME + "; nothing was sent");
		}
		Batch5bProtocol.checkLocations(config);
		if (!(config.budgetGuard() instanceof LedgerBudgetGuard ledger)) {
			throw new IllegalStateException("A Batch 5B run needs the ledger budget guard");
		}
		LedgerBudgetGuard.Totals used = ledger.totals();
		GroundedAnalysisGenerator generator = AnalysisTestSupport.generator(null, config.analysisResponseFormat());
		LiveAnalysisEvaluator.Chat none = (system, user, format) -> {
			throw new IllegalStateException("check only: nothing may be sent");
		};
		long planned = switch (step) {
			case SCHEMA_CHECK -> Step.SCHEMA_CHECK.requests;
			case ANALYSIS_NONE, ANALYSIS_LOW -> analysis(config, generator, none, "CHECK_ONLY").plannedReservation()
					.requests();
			case SECURITY_SUITE -> security(config, generator, none, "CHECK_ONLY").plannedReservation().requests();
		};
		Batch5bProtocol.check(config, step, false, used, planned);
		return "Batch 5B " + step.id + ": the configuration matches the protocol. Would send at most " + planned
				+ " requests (ledger now holds " + used.totalRequests() + "; at most " + step.cumulative
				+ " by the end of this step). Nothing was sent and the key file was not read.";
	}

	private static LiveAnalysisEvaluator analysis(LiveEvaluationConfig config, GroundedAnalysisGenerator generator,
			LiveAnalysisEvaluator.Chat chat, String providerKind) {
		return new LiveAnalysisEvaluator(LiveAnalysisEvaluator.cases(BenchmarkDataset.load()), generator, chat,
				config.cacheDir().resolve("analysis"), config.chatModel(), config.analysisResponseFormat(),
				config.chatMaxInputTokens(), config.chatMaxOutputTokens(), providerKind, config.chatSettings());
	}

	private static LiveSecuritySuiteEvaluator security(LiveEvaluationConfig config,
			GroundedAnalysisGenerator generator, LiveAnalysisEvaluator.Chat chat, String providerKind) {
		return new LiveSecuritySuiteEvaluator(LiveSecuritySuiteEvaluator.cases(), generator, chat,
				config.cacheDir().resolve("security-suite"), config.chatModel(), config.analysisResponseFormat(),
				config.chatMaxInputTokens(), config.chatMaxOutputTokens(), providerKind, config.chatSettings());
	}

	/**
	 * @param dryRun only for the offline dry run against a loopback server
	 * @return the private report written
	 */
	static Path execute(Path configFile, Step step, Path repositoryRoot, boolean dryRun) throws IOException {
		LiveEvaluationConfig config = LiveEvaluationConfig.loadForAnalysis(configFile, repositoryRoot);
		if (!Batch5bProtocol.applies(config)) {
			throw new IllegalStateException("A Batch 5B run needs " + Batch5bProtocol.PROPERTY + "="
					+ Batch5bProtocol.NAME + "; nothing was sent");
		}
		Batch5bProtocol.checkLocations(config);
		ProviderBudgetGuard guard = config.budgetGuard();
		if (!(guard instanceof LedgerBudgetGuard ledger)) {
			throw new IllegalStateException("A Batch 5B run needs the ledger budget guard");
		}
		LedgerBudgetGuard.Totals used = ledger.totals();
		LedgerBudgetGuard.Limits limits = ledger.limits();
		String providerKind = dryRun ? LiveAnalysisEvaluator.TEST_DOUBLE
				: LiveAnalysisEvaluator.LIVE + ":" + config.chatModel();
		GroundedAnalysisGenerator generator = AnalysisTestSupport.generator(null, config.analysisResponseFormat());

		// Everything is planned and checked before the key is read.
		Client client = new Client(config, guard);
		LiveAnalysisEvaluator analysis = analysis(config, generator, client::complete, providerKind);
		LiveSecuritySuiteEvaluator security = security(config, generator, client::complete, providerKind);
		long planned = switch (step) {
			case SCHEMA_CHECK -> Step.SCHEMA_CHECK.requests;
			case ANALYSIS_NONE, ANALYSIS_LOW -> analysis.plannedReservation().requests();
			case SECURITY_SUITE -> security.plannedReservation().requests();
		};
		Batch5bProtocol.check(config, step, dryRun, used, planned);

		LiveAnalysisEvaluator.Budget remaining = new LiveAnalysisEvaluator.Budget(
				Math.min(Math.min(limits.maxChatRequests() - used.chatRequests(),
						limits.maxTotalRequests() - used.totalRequests()), step.cumulative - used.totalRequests()),
				limits.maxChatInputTokens() - used.chatInputTokens(),
				limits.maxChatOutputTokens() - used.chatOutputTokens());
		CallTimer timer = new CallTimer();
		client.open(timer);
		ObjectNode report = switch (step) {
			case SCHEMA_CHECK -> LiveSchemaCheck.run(client.minimal()::complete, client::complete, generator,
					config.chatMaxInputTokens());
			case ANALYSIS_NONE, ANALYSIS_LOW -> analysis.run(remaining);
			case SECURITY_SUITE -> security.run(remaining);
		};
		ObjectMapper mapper = new ObjectMapper();
		ObjectNode wrapped = mapper.createObjectNode();
		wrapped.put("protocol", Batch5bProtocol.NAME).put("step", step.id).put("dryRun", dryRun)
				.put("providerKind", providerKind).put("model", config.chatModel())
				.put("reasoningEffort", config.chatReasoningEffort()).put("maxOutputTokens", config.chatMaxOutputTokens())
				.put("plannedRequests", planned);
		wrapped.set("result", report);
		wrapped.set("latency", timer.summary());
		wrapped.set("ledgerTotalsBeforeRun", mapper.valueToTree(used));
		wrapped.set("ledgerTotalsAfterRun", mapper.valueToTree(ledger.totals()));
		wrapped.set("ledgerLimits", mapper.valueToTree(limits));
		return Batch5bProtocol.writePrivateReport(config, "batch5b-" + step.id, wrapped);
	}

	/** Reads the key only when opened, after the protocol check. */
	private static final class Client {
		private final LiveEvaluationConfig config;
		private final ProviderBudgetGuard guard;
		private final OpenAiMetrics metrics = new OpenAiMetrics(new SimpleMeterRegistry());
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
			this.minimal = build(key, Batch5bProtocol.MINIMAL_OUTPUT_CAP);
		}

		private OpenAiChatClient build(String key, int maxOutputTokens) {
			return new OpenAiChatClient(config.chatBaseUrl(), key, config.chatModel(),
					config.chatOutputTokenParameter(), config.chatReasoningEffort(), config.chatInstructionRole(),
					maxOutputTokens, config.chatMaxInputTokens(), 60, 65536, config.maxAttempts(), guard, metrics);
		}

		OpenAiChatClient.Completion complete(String system, String user, java.util.Map<String, Object> format) {
			if (chat == null) {
				throw new IllegalStateException("No request may be sent before the protocol check");
			}
			return timer.time(() -> chat.complete(system, user, format));
		}

		LiveAnalysisEvaluator.Chat minimal() {
			return (system, user, format) -> timer.time(() -> minimal.complete(system, user, format));
		}
	}

}
