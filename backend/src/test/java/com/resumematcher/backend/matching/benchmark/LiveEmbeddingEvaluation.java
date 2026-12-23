package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.ai.LedgerBudgetGuard;
import com.resumematcher.backend.ai.ProviderBudgetGuard;
import com.resumematcher.backend.matching.OpenAiCompatibleEmbeddingClient;
import com.resumematcher.backend.observability.OpenAiMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * The live (paid) embedding evaluation. Its name keeps it out of every
 * ordinary test run (Surefire runs only *Test, Test*, *Tests and *TestCase),
 * and without {@code -Drjm.live.config} it does nothing. Synthetic benchmark
 * texts only. Run it only as described in docs/ai-safeguards.md:
 *
 * <pre>
 * ./mvnw test -Dtest=LiveEmbeddingEvaluation -Drjm.live.config=/absolute/path/live.properties
 * </pre>
 */
class LiveEmbeddingEvaluation {

	@Test
	void evaluate() throws IOException {
		String configPath = System.getProperty("rjm.live.config", "");
		Assumptions.assumeTrue(!configPath.isBlank(),
				"Live evaluation runs only with -Drjm.live.config=<absolute path to a live properties file>");
		LiveEvaluationConfig config = LiveEvaluationConfig.load(Path.of(configPath),
				Path.of("..").toAbsolutePath().normalize());
		ProviderBudgetGuard guard = config.budgetGuard();
		OpenAiCompatibleEmbeddingClient client = new OpenAiCompatibleEmbeddingClient(config.baseUrl(),
				config.readKey(), config.model(), config.maxInputTokens(), config.dimensions(), 20, 4 * 1024 * 1024,
				config.maxAttempts(), guard, new OpenAiMetrics(new SimpleMeterRegistry()));

		ObjectNode report = new LiveEmbeddingEvaluator(BenchmarkDataset.load(),
				BenchmarkDataset.load(BenchmarkDataset.CHALLENGE_RESOURCE), client,
				new EmbeddingCache(config.cacheDir(), config.model(), config.dimensions(),
						LiveEmbeddingEvaluator.PREPROCESSING),
				config.batchSize(), LiveEmbeddingEvaluator.LIVE + ":" + config.model()).run();
		if (guard instanceof LedgerBudgetGuard ledger) {
			report.set("ledgerTotalsAfterRun", new ObjectMapper().valueToTree(ledger.totals()));
			report.set("ledgerLimits", new ObjectMapper().valueToTree(ledger.limits()));
		}
		Path out = Path.of("target", "matching-benchmark", "live-embedding-report.json");
		Files.createDirectories(out.getParent());
		new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT).writeValue(out.toFile(), report);
	}

}
