package com.resumematcher.backend.matching;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.ai.ProviderBudgetGuard;
import com.resumematcher.backend.ai.ProviderCredentials;
import com.resumematcher.backend.ai.ProviderRequestExecutor;
import com.resumematcher.backend.ai.TokenEstimates;
import com.resumematcher.backend.observability.OpenAiMetrics;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Generic {@link EmbeddingClient} for any provider that exposes an
 * OpenAI-compatible "/embeddings" REST endpoint (request: {"model", "input"},
 * response: {"data": [{"embedding": [...], "index": ...}]}). Endpoint, key, and
 * model are entirely configuration-driven so no provider-specific logic lives here
 * or in any matcher that depends on this interface.
 *
 * <p>Every input must fit {@code embedding.api.max-input-tokens} (an upper
 * bound, see {@link TokenEstimates}); callers bound their text first. Every
 * returned vector is validated - present, finite, non-zero, and the same
 * dimension as the others (and as {@code embedding.api.dimensions} when set) -
 * so a bad vector fails here instead of producing a meaningless similarity.
 *
 * <p>The key and base URL are checked before anything is built from them
 * ({@link ProviderCredentials}): a missing or malformed key, or an invalid
 * URL, is refused with a fixed message and nothing is sent or reserved.
 */
@Component
public class OpenAiCompatibleEmbeddingClient implements EmbeddingClient {

	private static final Logger log = LoggerFactory.getLogger(OpenAiCompatibleEmbeddingClient.class);

	private final String baseUrl;
	private final String apiKey;
	private final ProviderCredentials.Problem keyProblem;
	private final String model;
	private final long maxInputTokens;
	private final int expectedDimensions;
	private final ProviderRequestExecutor executor;
	private final ProviderRequestExecutor.Settings settings;
	private final ProviderBudgetGuard budgetGuard;
	private final ObjectMapper objectMapper = new ObjectMapper();
	private final OpenAiMetrics openAiMetrics;

	@Autowired
	public OpenAiCompatibleEmbeddingClient(
			@Value("${embedding.api.base-url:}") String baseUrl,
			@Value("${embedding.api.key:}") String apiKey,
			@Value("${embedding.api.model:text-embedding-3-small}") String model,
			@Value("${embedding.api.max-input-tokens:4000}") long maxInputTokens,
			@Value("${embedding.api.dimensions:0}") int expectedDimensions,
			@Value("${embedding.api.timeout-seconds:10}") int timeoutSeconds,
			@Value("${embedding.api.max-response-bytes:4194304}") int maxResponseBytes,
			@Value("${ai.provider.max-attempts:2}") int maxAttempts,
			ProviderBudgetGuard budgetGuard,
			OpenAiMetrics openAiMetrics) {
		this.baseUrl = baseUrl;
		this.apiKey = ProviderCredentials.normalise(apiKey);
		this.keyProblem = ProviderCredentials.check(apiKey).orElse(null);
		if (baseUrl != null && !baseUrl.isBlank()) {
			// Reported once, without the value; every request is then refused.
			if (keyProblem == ProviderCredentials.Problem.MALFORMED) {
				log.warn("embedding.api.key is malformed (it must be a single token of printable ASCII characters); "
						+ "semantic matching will fall back to keyword matching until it is fixed");
			}
			if (!ProviderCredentials.isValidBaseUrl(baseUrl)) {
				log.warn("embedding.api.base-url is not a valid http(s) URL; semantic matching will fall back");
			}
		}
		this.model = model;
		this.maxInputTokens = maxInputTokens;
		this.expectedDimensions = expectedDimensions;
		this.budgetGuard = budgetGuard;
		this.executor = new ProviderRequestExecutor(Duration.ofSeconds(5), budgetGuard);
		this.settings = new ProviderRequestExecutor.Settings(maxAttempts, Duration.ofSeconds(timeoutSeconds),
				maxResponseBytes, Duration.ofMillis(500));
		this.openAiMetrics = openAiMetrics;
	}

	/** Defaults for everything but the endpoint - used by focused tests. */
	public OpenAiCompatibleEmbeddingClient(String baseUrl, String apiKey, String model, OpenAiMetrics openAiMetrics) {
		this(baseUrl, apiKey, model, 4000, 0, 10, 4194304, 1, ProviderBudgetGuard.UNLIMITED, openAiMetrics);
	}

	@Override
	public long maxInputTokens() {
		return maxInputTokens;
	}

	@Override
	public float[] embed(String text) {
		return embed(List.of(text)).get(0);
	}

	@Override
	public List<float[]> embed(List<String> texts) {
		if (texts.isEmpty()) {
			throw new EmbeddingException("No input to embed");
		}
		for (String text : texts) {
			if (text == null || text.isBlank()) {
				throw new EmbeddingException("Embedding input is empty");
			}
			if (TokenEstimates.upperBound(text) > maxInputTokens) {
				throw new EmbeddingException("Embedding input exceeds the configured limit");
			}
		}
		Object input = texts.size() == 1 ? texts.get(0) : texts;
		JsonNode dataNode = parseDataArray(requestEmbeddings(input, TokenEstimates.embeddingInputUpperBound(texts)));
		if (dataNode.size() != texts.size()) {
			throw new EmbeddingException(
					"Embedding API returned " + dataNode.size() + " embeddings for " + texts.size() + " inputs");
		}

		// The API doesn't guarantee response order matches request order, so each
		// entry is placed by its own "index" field rather than array position.
		// A single-input reply may omit the index.
		float[][] embeddings = new float[texts.size()][];
		for (JsonNode entry : dataNode) {
			int index = texts.size() == 1 && !entry.has("index") ? 0 : entry.path("index").asInt(-1);
			if (index < 0 || index >= embeddings.length || embeddings[index] != null) {
				throw new EmbeddingException("Embedding API response contained an invalid or duplicate index");
			}
			embeddings[index] = toVector(entry.path("embedding"));
		}
		int dimensions = embeddings[0].length;
		for (float[] embedding : embeddings) {
			if (embedding.length != dimensions || (expectedDimensions > 0 && embedding.length != expectedDimensions)) {
				throw new EmbeddingException("Embedding API returned vectors of an unexpected dimension");
			}
		}
		return new ArrayList<>(List.of(embeddings));
	}

	private String requestEmbeddings(Object input, long inputUpperBound) {
		Instant start = Instant.now();
		try {
			String result = callEmbeddingApi(input, inputUpperBound);
			openAiMetrics.recordEmbeddingCall(Duration.between(start, Instant.now()), true);
			return result;
		} catch (EmbeddingException e) {
			openAiMetrics.recordEmbeddingCall(Duration.between(start, Instant.now()), false);
			log.warn("OpenAI embedding call failed. Reason: {}", e.getMessage());
			throw e;
		}
	}

	private String callEmbeddingApi(Object input, long inputUpperBound) {
		if (baseUrl == null || baseUrl.isBlank()) {
			throw new EmbeddingException("Embedding API base URL is not configured");
		}
		if (!ProviderCredentials.isValidBaseUrl(baseUrl)) {
			throw new EmbeddingException("Embedding API base URL is not a valid URL");
		}
		if (keyProblem == ProviderCredentials.Problem.MISSING) {
			throw new EmbeddingException("Embedding API key is not configured");
		}
		if (keyProblem == ProviderCredentials.Problem.MALFORMED) {
			throw new EmbeddingException(
					"Embedding API key is malformed: it must be a single token of printable ASCII characters");
		}
		String requestJson;
		try {
			requestJson = objectMapper.writeValueAsString(Map.of("model", model, "input", input));
		} catch (IOException e) {
			throw new EmbeddingException("Embedding request could not be serialised", e);
		}

		ProviderRequestExecutor.Response response;
		try {
			response = executor.post(
					new ProviderBudgetGuard.Call(ProviderBudgetGuard.Kind.EMBEDDING, model, baseUrl, inputUpperBound, 0),
					URI.create(baseUrl + "/embeddings"), apiKey, requestJson, settings);
		} catch (ProviderRequestExecutor.ProviderCallException e) {
			throw new EmbeddingException(e.getMessage(), e);
		}

		if (response.status() != 200) {
			response.reservation().settleUnknown();
			throw new EmbeddingException("Embedding API returned status " + response.status());
		}
		JsonNode root;
		try {
			root = objectMapper.readTree(response.body());
		} catch (IOException e) {
			response.reservation().settleUnknown();
			// Not the cause: a parser's message can quote the provider's body.
			throw new EmbeddingException("Embedding API returned an unparseable response");
		}
		JsonNode promptTokens = root.path("usage").path("prompt_tokens");
		if (promptTokens.canConvertToLong()) {
			response.reservation().settle(promptTokens.asLong(), 0);
		} else {
			response.reservation().settleUnknown();
		}
		String returnedModel = root.path("model").asText("");
		if (returnedModel.isEmpty() ? budgetGuard.enforcing() : !returnedModel.startsWith(model)) {
			throw new EmbeddingException("Embedding API answered with an unexpected model");
		}
		return response.body();
	}

	private JsonNode parseDataArray(String responseBody) {
		JsonNode dataNode;
		try {
			dataNode = objectMapper.readTree(responseBody).path("data");
		} catch (IOException e) {
			throw new EmbeddingException("Embedding API returned an unparseable response");
		}

		if (!dataNode.isArray()) {
			throw new EmbeddingException("Embedding API response did not contain an embedding array");
		}
		return dataNode;
	}

	private float[] toVector(JsonNode embeddingNode) {
		if (!embeddingNode.isArray() || embeddingNode.isEmpty()) {
			throw new EmbeddingException("Embedding API response did not contain an embedding array");
		}
		float[] embedding = new float[embeddingNode.size()];
		double squaredNorm = 0;
		for (int i = 0; i < embeddingNode.size(); i++) {
			JsonNode value = embeddingNode.get(i);
			if (!value.isNumber()) {
				throw new EmbeddingException("Embedding API returned a non-numeric vector component");
			}
			float component = (float) value.asDouble();
			if (!Float.isFinite(component)) {
				throw new EmbeddingException("Embedding API returned a non-finite vector component");
			}
			embedding[i] = component;
			squaredNorm += (double) component * component;
		}
		if (squaredNorm == 0) {
			throw new EmbeddingException("Embedding API returned a zero vector");
		}
		return embedding;
	}

}
