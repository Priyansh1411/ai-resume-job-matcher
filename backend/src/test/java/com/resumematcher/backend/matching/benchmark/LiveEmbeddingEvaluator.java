package com.resumematcher.backend.matching.benchmark;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.ai.BoundedText;
import com.resumematcher.backend.ai.PersonalDataMinimizer;
import com.resumematcher.backend.ai.TokenEstimates;
import com.resumematcher.backend.matching.CosineSimilarity;
import com.resumematcher.backend.matching.EmbeddingClient;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Job;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Resume;

/**
 * Modes C (semantic: the cosine similarity alone, as a ranking signal) and D
 * (hybrid: {@code round((1 - alpha) * keyword-v2 + alpha * similarity)}) on
 * the benchmark, next to A and B. Alpha is tuned on the development split
 * only. Texts are preprocessed exactly as in production: personal data
 * removed, then bounded to the client's input limit.
 *
 * <p>Results are a measurement of whatever {@link EmbeddingClient} it is
 * given. The offline tests give it a deterministic test double, and the
 * report says so: those numbers measure the double, not any real model.
 *
 * <p>Before the first call the planned worst case (one request per batch of
 * texts not yet cached, and the sum of their input upper bounds) is checked
 * against what is left of the embedding budget; the run sends nothing if it
 * does not fit. The ledger still enforces every call.
 */
final class LiveEmbeddingEvaluator {

	static final String PREPROCESSING = "personal-data-minimizer-v1+bounded-text-v1";
	static final double[] ALPHAS = {0.1, 0.2, 0.3, 0.4, 0.5};
	static final String TEST_DOUBLE = "TEST_DOUBLE";
	static final String LIVE = "LIVE";

	private final BenchmarkDataset original;
	private final BenchmarkDataset challenge;
	private final EmbeddingClient client;
	private final EmbeddingCache cache;
	private final int batchSize;
	private final String providerKind;
	private final PersonalDataMinimizer minimizer = new PersonalDataMinimizer();
	private final ObjectMapper mapper = new ObjectMapper();
	private final Map<String, float[]> vectors = new HashMap<>();
	private int requests;
	private int cacheHits;

	/** What is left of the embedding budget when the run starts. */
	record Budget(long requests, long inputTokens) {

		static final Budget UNLIMITED = new Budget(Long.MAX_VALUE, Long.MAX_VALUE);
	}

	/** The texts to embed and the worst case of embedding the ones not cached yet. */
	record Plan(int texts, int cached, int toEmbed, int requests, long inputUpperBound) {
	}

	LiveEmbeddingEvaluator(BenchmarkDataset original, BenchmarkDataset challenge, EmbeddingClient client,
			EmbeddingCache cache, int batchSize, String providerKind) {
		if (batchSize < 1 || batchSize > 64) {
			throw new IllegalArgumentException("batch size must be 1-64");
		}
		this.original = original;
		this.challenge = challenge;
		this.client = client;
		this.cache = cache;
		this.batchSize = batchSize;
		this.providerKind = providerKind;
	}

	/** Without a budget check: for the offline test double only. */
	ObjectNode run() {
		return run(Budget.UNLIMITED);
	}

	Plan plan() {
		Set<String> texts = preparedTexts();
		List<String> missing = texts.stream().filter(t -> cache.get(t).isEmpty()).toList();
		int batches = (missing.size() + batchSize - 1) / batchSize;
		return new Plan(texts.size(), texts.size() - missing.size(), missing.size(), batches,
				TokenEstimates.embeddingInputUpperBound(missing));
	}

	ObjectNode run(Budget remaining) {
		Plan plan = plan();
		if (plan.requests() > remaining.requests() || plan.inputUpperBound() > remaining.inputTokens()) {
			ObjectNode refused = mapper.createObjectNode();
			refused.put("providerKind", providerKind);
			refused.set("plannedReservation", mapper.valueToTree(plan));
			refused.set("remainingBudgetAtStart", mapper.valueToTree(remaining));
			refused.put("refused", "The planned worst case does not fit the remaining budget; nothing was sent.");
			return refused;
		}
		embedAll();
		ModeComparison metrics = new ModeComparison(original, challenge);
		ModeComparison.Tuned tuned = ModeComparison.productionDefaults();
		BenchmarkPipeline a = new LegacyKeywordV1Pipeline();
		BenchmarkPipeline b = tuned.pipeline();
		BenchmarkPipeline c = new Rescored(b, this::similarity);

		ObjectNode report = mapper.createObjectNode();
		report.put("providerKind", providerKind);
		if (TEST_DOUBLE.equals(providerKind)) {
			report.put("warning", "Computed with a deterministic test double. Not a measure of any real model.");
		}
		report.put("preprocessing", PREPROCESSING);
		report.set("plannedReservation", mapper.valueToTree(plan));
		if (remaining != Budget.UNLIMITED) {
			report.set("remainingBudgetAtStart", mapper.valueToTree(remaining));
		}
		report.put("texts", vectors.size());
		report.put("embeddingRequests", requests);
		report.put("cacheHits", cacheHits);

		double alpha = tuneAlpha(metrics, b);
		BenchmarkPipeline d = hybrid(b, alpha);
		ObjectNode tuning = report.putObject("hybridTuning");
		tuning.put("split", "dev");
		tuning.put("rule", "Highest NDCG@3 on dev, then pairwise accuracy; ties keep the smaller alpha.");
		ArrayNode grid = tuning.putArray("grid");
		for (double candidate : ALPHAS) {
			ObjectNode ranking = metrics.ranking(original, hybrid(b, candidate), ModeComparison.inSplit("dev"));
			grid.addObject().put("alpha", candidate).put("ndcgAt3", ranking.get("ndcgAt3").asDouble())
					.put("pairwiseAccuracy", ranking.get("pairwiseAccuracy").asDouble());
		}
		tuning.put("chosenAlpha", alpha);

		ObjectNode results = report.putObject("results");
		ObjectNode originalResults = results.putObject("original");
		for (String split : List.of("dev", "heldout")) {
			originalResults.set(split, modes(metrics, original, ModeComparison.inSplit(split), a, b, c, d));
		}
		results.putObject("challenge").set("challenge",
				modes(metrics, challenge, ModeComparison.inSplit("challenge"), a, b, c, d));

		boolean hybridNotWorse = true;
		for (String key : List.of("/original/heldout", "/challenge/challenge")) {
			for (String metric : List.of("ndcgAt3", "pairwiseAccuracy")) {
				hybridNotWorse &= results.at(key + "/D/ranking/" + metric).asDouble()
						>= results.at(key + "/B/ranking/" + metric).asDouble();
			}
		}
		report.put("hybridNotWorseThanKeywordV2", hybridNotWorse);

		LiveEmbeddingDiagnostics diagnostics = new LiveEmbeddingDiagnostics();
		Map<String, BenchmarkPipeline> modes = new LinkedHashMap<>();
		modes.put("A", a);
		modes.put("B", b);
		modes.put("C", c);
		modes.put("D", d);
		ObjectNode diagnosed = report.putObject("diagnostics");
		diagnosed.put("note", "Descriptive slices for error analysis; small, author-tagged, and not used to choose"
				+ " anything. Outcomes per ordered pair: correct, tied or inverted.");
		ObjectNode originalDiagnostics = diagnosed.putObject("original");
		for (String split : List.of("dev", "heldout")) {
			originalDiagnostics.set(split, diagnostics.diagnose(original, ModeComparison.inSplit(split), modes, "B"));
		}
		diagnosed.putObject("challenge").set("challenge",
				diagnostics.diagnose(challenge, ModeComparison.inSplit("challenge"), modes, "B"));
		report.put("productionChange", "None. The hybrid is never enabled automatically; a decision to ship it"
				+ " needs this report from a real model, reviewed by a person.");
		return report;
	}

	private ObjectNode modes(ModeComparison metrics, BenchmarkDataset dataset, Predicate<Job> jobs,
			BenchmarkPipeline... pipelines) {
		ObjectNode node = mapper.createObjectNode();
		String[] names = {"A", "B", "C", "D"};
		for (int i = 0; i < pipelines.length; i++) {
			ObjectNode mode = node.putObject(names[i]);
			mode.set("ranking", metrics.ranking(dataset, pipelines[i], jobs));
			mode.set("scoreByRelevance", metrics.scoreByRelevance(dataset, pipelines[i], jobs));
		}
		return node;
	}

	private double tuneAlpha(ModeComparison metrics, BenchmarkPipeline keyword) {
		double best = ALPHAS[0];
		double[] bestKey = null;
		for (double alpha : ALPHAS) {
			ObjectNode ranking = metrics.ranking(original, hybrid(keyword, alpha), ModeComparison.inSplit("dev"));
			double[] key = {ranking.get("ndcgAt3").asDouble(), ranking.get("pairwiseAccuracy").asDouble()};
			if (bestKey == null || key[0] > bestKey[0] || (key[0] == bestKey[0] && key[1] > bestKey[1])) {
				best = alpha;
				bestKey = key;
			}
		}
		return best;
	}

	private BenchmarkPipeline hybrid(BenchmarkPipeline keyword, double alpha) {
		return new Rescored(keyword, (job, resume) -> (int) Math.round(
				(1 - alpha) * keyword.score(job, resume) + alpha * similarity(job, resume)));
	}

	int similarity(Job job, Resume resume) {
		double cosine = CosineSimilarity.compute(vectors.get(prepare(resume.text())), vectors.get(prepare(job.text())));
		return (int) Math.round(Math.max(0, Math.min(1, cosine)) * 100);
	}

	private String prepare(String text) {
		return BoundedText.of(minimizer.minimize(text).text(), client.maxInputTokens()).text();
	}

	private Set<String> preparedTexts() {
		Set<String> texts = new LinkedHashSet<>();
		for (BenchmarkDataset dataset : List.of(original, challenge)) {
			dataset.jobs().forEach(j -> texts.add(prepare(j.text())));
			dataset.resumes().forEach(r -> texts.add(prepare(r.text())));
		}
		return texts;
	}

	private void embedAll() {
		List<String> missing = new ArrayList<>();
		for (String text : preparedTexts()) {
			cache.get(text).ifPresentOrElse(v -> {
				vectors.put(text, v);
				cacheHits++;
			}, () -> missing.add(text));
		}
		for (int from = 0; from < missing.size(); from += batchSize) {
			List<String> batch = missing.subList(from, Math.min(missing.size(), from + batchSize));
			requests++;
			List<float[]> embedded = client.embed(batch);
			if (embedded.size() != batch.size()) {
				throw new IllegalStateException("The provider returned the wrong number of embeddings");
			}
			for (int i = 0; i < batch.size(); i++) {
				cache.put(batch.get(i), embedded.get(i));
				vectors.put(batch.get(i), embedded.get(i));
			}
		}
	}

	interface Scorer {
		int score(Job job, Resume resume);
	}

	/** Same extraction as the wrapped pipeline, different score. */
	private record Rescored(BenchmarkPipeline extraction, Scorer scorer) implements BenchmarkPipeline {

		@Override
		public Set<String> vocabulary() {
			return extraction.vocabulary();
		}

		@Override
		public Set<String> resumeSkills(String resumeText) {
			return extraction.resumeSkills(resumeText);
		}

		@Override
		public JobSkills jobSkills(String jobDescriptionText) {
			return extraction.jobSkills(jobDescriptionText);
		}

		@Override
		public int score(Job job, Resume resume) {
			return scorer.score(job, resume);
		}

		@Override
		public int labelledScore(Job job, Resume resume) {
			return extraction.labelledScore(job, resume);
		}
	}

}
