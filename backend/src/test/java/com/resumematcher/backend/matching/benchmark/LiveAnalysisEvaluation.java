package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.ai.LedgerBudgetGuard;
import com.resumematcher.backend.ai.ProviderBudgetGuard;
import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;
import com.resumematcher.backend.analysis.OpenAiChatClient;
import com.resumematcher.backend.observability.OpenAiMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * The live (paid) grounded-analysis evaluation. Its name keeps it out of
 * every ordinary test run (Surefire runs only *Test, Test*, *Tests and
 * *TestCase), and without {@code -Drjm.live.config} it does nothing.
 * Synthetic cases only. Run it only as described in docs/ai-safeguards.md:
 *
 * <pre>
 * ./mvnw test -Dtest=LiveAnalysisEvaluation -Drjm.live.config=/absolute/path/live.properties
 * </pre>
 */
class LiveAnalysisEvaluation {

	@Test
	void evaluate() throws IOException {
		String configPath = System.getProperty("rjm.live.config", "");
		Assumptions.assumeTrue(!configPath.isBlank(),
				"Live evaluation runs only with -Drjm.live.config=<absolute path to a live properties file>");
		LiveEvaluationConfig config = LiveEvaluationConfig.loadForAnalysis(Path.of(configPath),
				Path.of("..").toAbsolutePath().normalize()).withoutProtocol();
		ProviderBudgetGuard guard = config.budgetGuard();
		if (!(guard instanceof LedgerBudgetGuard ledger)) {
			throw new IllegalStateException("A live evaluation needs the ledger budget guard");
		}
		OpenAiChatClient client = new OpenAiChatClient(config.chatBaseUrl(), config.readKey(), config.chatModel(),
				config.chatOutputTokenParameter(), config.chatReasoningEffort(), config.chatInstructionRole(),
				config.chatMaxOutputTokens(), config.chatMaxInputTokens(), 30,
				65536, config.maxAttempts(), guard, new OpenAiMetrics(new SimpleMeterRegistry()));
		GroundedAnalysisGenerator generator = AnalysisTestSupport.generator(client, config.analysisResponseFormat());

		LedgerBudgetGuard.Limits limits = ledger.limits();
		LedgerBudgetGuard.Totals used = ledger.totals();
		LiveAnalysisEvaluator.Budget remaining = new LiveAnalysisEvaluator.Budget(
				Math.min(limits.maxChatRequests() - used.chatRequests(), limits.maxTotalRequests() - used.totalRequests()),
				limits.maxChatInputTokens() - used.chatInputTokens(),
				limits.maxChatOutputTokens() - used.chatOutputTokens());

		CallTimer timer = new CallTimer();
		ObjectNode report = new LiveAnalysisEvaluator(LiveAnalysisEvaluator.cases(BenchmarkDataset.load()), generator,
				(system, user, format) -> timer.time(() -> client.complete(system, user, format)),
				config.cacheDir().resolve("analysis"), config.chatModel(),
				config.analysisResponseFormat(), config.chatMaxInputTokens(), config.chatMaxOutputTokens(),
				LiveAnalysisEvaluator.LIVE + ":" + config.chatModel(), config.chatSettings()).run(remaining);
		report.set("latency", timer.summary());
		report.set("ledgerTotalsBeforeRun", new ObjectMapper().valueToTree(used));
		report.set("ledgerTotalsAfterRun", new ObjectMapper().valueToTree(ledger.totals()));
		report.set("ledgerLimits", new ObjectMapper().valueToTree(limits));
		Path out = Path.of("target", "matching-benchmark", "live-analysis-report.json");
		Files.createDirectories(out.getParent());
		new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT).writeValue(out.toFile(), report);
	}

}
