package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.ai.BudgetExceededException;
import com.resumematcher.backend.ai.ProviderBudgetGuard;
import com.resumematcher.backend.matching.EmbeddingClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Offline checks of the live evaluation harness. Nothing here reaches a
 * network: the embedding client is a deterministic test double, and the
 * report it produces says so.
 */
class LiveEmbeddingEvaluatorTest {

	@TempDir
	Path temp;

	/** Hashes words into a small vector: deterministic, and meaningless as a model. */
	static final class HashingEmbeddings implements EmbeddingClient {

		final AtomicInteger calls = new AtomicInteger();
		final List<Integer> batchSizes = new ArrayList<>();

		@Override
		public long maxInputTokens() {
			return 4000;
		}

		@Override
		public float[] embed(String text) {
			return embed(List.of(text)).get(0);
		}

		@Override
		public List<float[]> embed(List<String> texts) {
			calls.incrementAndGet();
			batchSizes.add(texts.size());
			List<float[]> vectors = new ArrayList<>();
			for (String text : texts) {
				float[] vector = new float[8];
				for (String word : text.toLowerCase().split("\\W+")) {
					if (!word.isEmpty()) {
						vector[Math.floorMod(hash(word), 8)] += 1;
					}
				}
				vector[0] += 0.001f;
				vectors.add(vector);
			}
			return vectors;
		}

		private static int hash(String word) {
			try {
				byte[] digest = MessageDigest.getInstance("SHA-256").digest(word.getBytes(StandardCharsets.UTF_8));
				return digest[0];
			} catch (NoSuchAlgorithmException e) {
				throw new IllegalStateException(e);
			}
		}
	}

	private LiveEmbeddingEvaluator evaluator(EmbeddingClient client, Path cache) {
		return new LiveEmbeddingEvaluator(BenchmarkDataset.load(),
				BenchmarkDataset.load(BenchmarkDataset.CHALLENGE_RESOURCE), client,
				new EmbeddingCache(cache, "test-double", 8, LiveEmbeddingEvaluator.PREPROCESSING), 16,
				LiveEmbeddingEvaluator.TEST_DOUBLE);
	}

	@Test
	void theLiveRunnerIsNeverPickedUpByOrdinaryTestRuns() {
		String name = LiveEmbeddingEvaluation.class.getSimpleName();
		assertThat(name).doesNotStartWith("Test").doesNotEndWith("Test").doesNotEndWith("Tests")
				.doesNotEndWith("TestCase");
	}

	@Test
	void aTestDoubleReportSaysItMeasuresNoRealModel() {
		ObjectNode report = evaluator(new HashingEmbeddings(), temp.resolve("cache")).run();
		assertThat(report.get("providerKind").asText()).isEqualTo(LiveEmbeddingEvaluator.TEST_DOUBLE);
		assertThat(report.get("warning").asText()).contains("Not a measure of any real model");
		assertThat(report.at("/hybridTuning/split").asText()).isEqualTo("dev");
		assertThat(report.at("/results/original/heldout/D/ranking/ndcgAt3").isNumber()).isTrue();
		assertThat(report.get("productionChange").asText()).startsWith("None.");
	}

	@Test
	void cachedEmbeddingsAreNotRequestedAgainAndBatchesAreBounded() {
		Path cache = temp.resolve("cache");
		HashingEmbeddings first = new HashingEmbeddings();
		ObjectNode firstReport = evaluator(first, cache).run();
		assertThat(first.calls.get()).isPositive();
		assertThat(first.batchSizes).allSatisfy(size -> assertThat(size).isBetween(1, 16));
		assertThat(firstReport.get("cacheHits").asInt()).isZero();

		HashingEmbeddings second = new HashingEmbeddings();
		ObjectNode secondReport = evaluator(second, cache).run();
		assertThat(second.calls.get()).isZero();
		assertThat(secondReport.get("embeddingRequests").asInt()).isZero();
		assertThat(secondReport.get("cacheHits").asInt()).isEqualTo(firstReport.get("texts").asInt());
		assertThat(secondReport.get("results")).isEqualTo(firstReport.get("results"));
	}

	@Test
	void theCacheIsKeyedByModelDimensionsAndPreprocessing() {
		Path dir = temp.resolve("cache");
		new EmbeddingCache(dir, "model-a", 2, "p1").put("text", new float[] {1, 2});
		assertThat(new EmbeddingCache(dir, "model-a", 2, "p1").get("text")).isPresent();
		assertThat(new EmbeddingCache(dir, "model-b", 2, "p1").get("text")).isEmpty();
		assertThat(new EmbeddingCache(dir, "model-a", 3, "p1").get("text")).isEmpty();
		assertThat(new EmbeddingCache(dir, "model-a", 2, "p2").get("text")).isEmpty();
		assertThat(new EmbeddingCache(dir, "model-a", 2, "p1").get("other text")).isEmpty();
	}

	private Path keyFile(Path dir, String permissions) throws IOException {
		Files.createDirectories(dir);
		Path key = dir.resolve("provider-key");
		Files.writeString(key, "test-not-a-real-key\n");
		Files.setPosixFilePermissions(key, PosixFilePermissions.fromString(permissions));
		return key;
	}

	private Path properties(Path key, String... overrides) throws IOException {
		StringBuilder text = new StringBuilder("""
				ai.live-evaluation=true
				ai.budget.enabled=true
				ai.budget.ledger-path=%s
				ai.budget.max-embedding-requests=100
				ai.budget.max-embedding-input-tokens=50000
				ai.budget.max-chat-requests=30
				ai.budget.max-chat-input-tokens=60000
				ai.budget.max-chat-output-tokens=30000
				ai.budget.max-total-requests=130
				ai.budget.max-cost-usd=0.10
				ai.budget.allowed-base-urls=http://127.0.0.1:9
				ai.budget.priced-models=test-embedding
				ai.budget.price.test-embedding.input-usd-per-million=0.02
				ai.live.key-file=%s
				ai.live.cache-dir=%s
				embedding.api.base-url=http://127.0.0.1:9
				embedding.api.model=test-embedding
				embedding.api.dimensions=8
				""".formatted(temp.resolve("ledger.json"), key, temp.resolve("cache")));
		for (String override : overrides) {
			text.append(override).append('\n');
		}
		Path file = temp.resolve("live.properties");
		Files.writeString(file, text);
		return file;
	}

	@Test
	void aCompleteConfigurationBuildsAnEnforcingGuardThatRejectsOtherHosts() throws IOException {
		Path repository = temp.resolve("repository");
		Files.createDirectories(repository);
		LiveEvaluationConfig config = LiveEvaluationConfig.load(properties(keyFile(temp.resolve("keys"), "rw-------")),
				repository);
		ProviderBudgetGuard guard = config.budgetGuard();
		assertThat(guard.enforcing()).isTrue();
		assertThat(config.maxAttempts()).isEqualTo(1);
		assertThatThrownBy(() -> guard.reserve(new ProviderBudgetGuard.Call(ProviderBudgetGuard.Kind.EMBEDDING,
				"test-embedding", "https://example.invalid/v1", 10, 0))).isInstanceOf(BudgetExceededException.class);
		assertThatThrownBy(() -> guard.reserve(new ProviderBudgetGuard.Call(ProviderBudgetGuard.Kind.EMBEDDING,
				"unpriced-model", "http://127.0.0.1:9", 10, 0))).isInstanceOf(BudgetExceededException.class);
	}

	@Test
	void refusesAnIncompleteOrUnsafeConfiguration() throws IOException {
		Path repository = temp.resolve("repository");
		Files.createDirectories(repository);
		Path safeKey = keyFile(temp.resolve("keys"), "rw-------");

		assertThatThrownBy(() -> LiveEvaluationConfig.load(properties(safeKey, "ai.live-evaluation=false"), repository))
				.hasMessageContaining("ai.live-evaluation=true");
		assertThatThrownBy(() -> LiveEvaluationConfig.load(properties(safeKey, "ai.budget.enabled=false"), repository))
				.hasMessageContaining("ai.budget.enabled=true");
		assertThatThrownBy(() -> LiveEvaluationConfig.load(
				properties(keyFile(temp.resolve("open"), "rw-r--r--")), repository))
				.hasMessageContaining("only by its owner");
		assertThatThrownBy(() -> LiveEvaluationConfig.load(
				properties(keyFile(repository.resolve("keys"), "rw-------")), repository))
				.hasMessageContaining("outside the repository");
		assertThatThrownBy(() -> LiveEvaluationConfig.load(
				properties(safeKey, "ai.live.cache-dir=" + repository.resolve("cache")), repository))
				.hasMessageContaining("cache must be outside");
		assertThatThrownBy(() -> LiveEvaluationConfig.load(properties(safeKey, "embedding.api.key=inline"),
				repository)).hasMessageContaining("not in the properties file");
		assertThatThrownBy(() -> LiveEvaluationConfig.load(properties(safeKey, "embedding.api.dimensions=0"),
				repository)).hasMessageContaining("dimensions");
		assertThatThrownBy(() -> LiveEvaluationConfig.load(properties(safeKey, "ai.live.key-file=relative/key"),
				repository)).hasMessageContaining("absolute");
		assertThatThrownBy(() -> LiveEvaluationConfig.load(properties(safeKey, "ai.budget.max-cost-usd="),
				repository).budgetGuard()).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void theConnectivityCheckIsNeverPickedUpByOrdinaryTestRuns() {
		String name = LiveConnectivityCheck.class.getSimpleName();
		assertThat(name).doesNotStartWith("Test").doesNotEndWith("Test").doesNotEndWith("Tests")
				.doesNotEndWith("TestCase");
	}

	@Test
	void aDamagedCacheEntryIsAMissNotAVector() throws IOException {
		Path dir = temp.resolve("cache");
		EmbeddingCache cache = new EmbeddingCache(dir, "model-a", 2, "p1");
		cache.put("text", new float[] {1, 2});
		Path file;
		try (var files = Files.list(dir)) {
			file = files.filter(f -> f.toString().endsWith(".json")).findFirst().orElseThrow();
		}
		for (String vector : List.of("[0, 0]", "[1, \"NaN\"]", "[1, \"2\"]", "[1, null]", "[1e999, 1]")) {
			Files.writeString(file, "{\"model\":\"model-a\",\"dimensions\":2,\"preprocessing\":\"p1\",\"vector\":"
					+ vector + "}");
			assertThat(cache.get("text")).as(vector).isEmpty();
		}
		Files.writeString(file, "not json");
		assertThat(cache.get("text")).isEmpty();
	}

	@Test
	void refusesToStartWhenThePlanDoesNotFitAndSendsNothing() {
		HashingEmbeddings client = new HashingEmbeddings();
		LiveEmbeddingEvaluator.Plan plan = evaluator(client, temp.resolve("cache")).plan();
		assertThat(plan.cached()).isZero();
		assertThat(plan.requests()).isEqualTo((plan.toEmbed() + 15) / 16);

		ObjectNode tooFewRequests = evaluator(client, temp.resolve("cache"))
				.run(new LiveEmbeddingEvaluator.Budget(plan.requests() - 1, 50_000));
		ObjectNode tooFewTokens = evaluator(client, temp.resolve("cache"))
				.run(new LiveEmbeddingEvaluator.Budget(100, plan.inputUpperBound() - 1));
		assertThat(tooFewRequests.get("refused").asText()).contains("nothing was sent");
		assertThat(tooFewTokens.get("refused").asText()).contains("nothing was sent");
		assertThat(client.calls).hasValue(0);

		ObjectNode report = evaluator(client, temp.resolve("cache"))
				.run(new LiveEmbeddingEvaluator.Budget(plan.requests(), plan.inputUpperBound()));
		assertThat(report.has("refused")).isFalse();
		assertThat(client.calls).hasValue(plan.requests());
		assertThat(evaluator(new HashingEmbeddings(), temp.resolve("cache")).plan().requests()).isZero();
	}

	@Test
	void theAuthorisedEmbeddingBudgetCoversTheWholePlan() {
		LiveEmbeddingEvaluator.Plan plan = evaluator(new HashingEmbeddings(), temp.resolve("cache")).plan();
		assertThat(plan.requests()).isLessThanOrEqualTo(100);
		assertThat(plan.inputUpperBound()).isLessThanOrEqualTo(50_000);
	}

	@Test
	void diagnosticsCompareEveryModeWithKeywordV2() {
		ObjectNode report = evaluator(new HashingEmbeddings(), temp.resolve("cache")).run();
		ObjectNode challenge = (ObjectNode) report.at("/diagnostics/challenge/challenge");
		assertThat(challenge.at("/byTag/keyword-stuffing/orderedPairs").asInt()).isPositive();
		assertThat(challenge.at("/byTag/synonyms/B/pairwiseAccuracy").isNumber()).isTrue();
		assertThat(challenge.at("/pairChangesVsB").has("B")).isFalse();
		for (String mode : List.of("A", "C", "D")) {
			ObjectNode changes = (ObjectNode) challenge.at("/pairChangesVsB/" + mode);
			assertThat(changes.get("improved").asInt()).isEqualTo(changes.get("improvedPairs").size());
			assertThat(changes.get("worsened").asInt()).isEqualTo(changes.get("worsenedPairs").size());
		}
		assertThat(challenge.get("challengeTagCases").size()).isPositive();
		challenge.get("challengeTagCases").forEach(row -> {
			assertThat(row.get("tags").toString()).doesNotContain("\"strong\"", "\"partial\"", "\"unrelated\"");
			assertThat(row.at("/modes/B/rank").asInt()).isBetween(1, row.get("candidatesInJob").asInt());
		});
		// The ordered pairs are the ones the ranking metric counts.
		assertThat(report.at("/diagnostics/original/heldout/orderedPairs").asInt())
				.isEqualTo(report.at("/results/original/heldout/B/ranking/orderedPairs").asInt());
	}

	@Test
	void theLiveRunnerDoesNothingWithoutAnExplicitConfiguration() {
		assertThat(System.getProperty("rjm.live.config")).isNull();
	}

}
