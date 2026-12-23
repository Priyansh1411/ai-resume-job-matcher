package com.resumematcher.backend.analysis;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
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
 * Thin wrapper around an OpenAI-compatible "/chat/completions" endpoint.
 * Endpoint, key and model are configuration-driven, like the embedding client.
 *
 * <p>Bounded in both directions: the request's input is checked against
 * {@code chat.api.max-input-tokens} (a conservative upper bound, see
 * {@link TokenEstimates}) and refused unsent if over it, and the output is
 * capped with the provider's output-token parameter - {@code max_completion_tokens}
 * for the current OpenAI Chat Completions API, {@code max_tokens} for older
 * compatible servers, or omitted ({@code chat.api.output-token-parameter}).
 * A reply that didn't finish normally (e.g. cut off at the cap), came from a
 * different model than configured, or is larger than the response limit is
 * rejected rather than partially used.
 *
 * <p>The key and base URL are checked before anything is built from them
 * ({@link ProviderCredentials}): a missing or malformed key, or an invalid
 * URL, is refused with a fixed message and nothing is sent or reserved.
 */
@Component
public class OpenAiChatClient {

	private static final Logger log = LoggerFactory.getLogger(OpenAiChatClient.class);

	static final Map<String, Object> JSON_OBJECT_FORMAT = Map.of("type", "json_object");

	private final String baseUrl;
	private final String apiKey;
	private final ProviderCredentials.Problem keyProblem;
	private final String model;
	private final String outputTokenParameter;
	private final int maxOutputTokens;
	private final long maxInputTokens;
	private final ProviderRequestExecutor executor;
	private final ProviderRequestExecutor.Settings settings;
	private final ProviderBudgetGuard budgetGuard;
	private final ObjectMapper objectMapper = new ObjectMapper();
	private final OpenAiMetrics openAiMetrics;

	/** The provider's reply: its message content and, when reported, its usage. */
	public record Completion(String content, Long inputTokens, Long outputTokens) {
	}

	@Autowired
	public OpenAiChatClient(
			@Value("${chat.api.base-url:}") String baseUrl,
			@Value("${chat.api.key:}") String apiKey,
			@Value("${chat.api.model:gpt-4o-mini}") String model,
			@Value("${chat.api.output-token-parameter:max_completion_tokens}") String outputTokenParameter,
			@Value("${chat.api.max-output-tokens:1000}") int maxOutputTokens,
			@Value("${chat.api.max-input-tokens:8000}") long maxInputTokens,
			@Value("${chat.api.timeout-seconds:30}") int timeoutSeconds,
			@Value("${chat.api.max-response-bytes:65536}") int maxResponseBytes,
			@Value("${ai.provider.max-attempts:2}") int maxAttempts,
			ProviderBudgetGuard budgetGuard,
			OpenAiMetrics openAiMetrics) {
		if (!List.of("max_completion_tokens", "max_tokens", "none").contains(outputTokenParameter)) {
			throw new IllegalStateException(
					"chat.api.output-token-parameter must be max_completion_tokens, max_tokens or none");
		}
		if (maxOutputTokens < 1) {
			throw new IllegalStateException("chat.api.max-output-tokens must be positive");
		}
		this.baseUrl = baseUrl;
		this.apiKey = ProviderCredentials.normalise(apiKey);
		this.keyProblem = ProviderCredentials.check(apiKey).orElse(null);
		if (baseUrl != null && !baseUrl.isBlank()) {
			// Reported once, without the value; every request is then refused.
			if (keyProblem == ProviderCredentials.Problem.MALFORMED) {
				log.warn("chat.api.key is malformed (it must be a single token of printable ASCII characters); "
						+ "AI analysis requests will be refused until it is fixed");
			}
			if (!ProviderCredentials.isValidBaseUrl(baseUrl)) {
				log.warn("chat.api.base-url is not a valid http(s) URL; AI analysis requests will be refused");
			}
		}
		this.model = model;
		this.outputTokenParameter = outputTokenParameter;
		this.maxOutputTokens = maxOutputTokens;
		this.maxInputTokens = maxInputTokens;
		this.budgetGuard = budgetGuard;
		this.executor = new ProviderRequestExecutor(Duration.ofSeconds(5), budgetGuard);
		this.settings = new ProviderRequestExecutor.Settings(maxAttempts, Duration.ofSeconds(timeoutSeconds),
				maxResponseBytes, Duration.ofMillis(500));
		this.openAiMetrics = openAiMetrics;
	}

	/** Defaults for everything but the endpoint - used by focused tests. */
	public OpenAiChatClient(String baseUrl, String apiKey, String model, OpenAiMetrics openAiMetrics) {
		this(baseUrl, apiKey, model, "max_completion_tokens", 1000, 8000, 30, 65536, 1,
				ProviderBudgetGuard.UNLIMITED, openAiMetrics);
	}

	public long maxInputTokens() {
		return maxInputTokens;
	}

	/** Completes with a plain JSON-object response format. */
	public String complete(String systemPrompt, String userPrompt) {
		return complete(systemPrompt, userPrompt, JSON_OBJECT_FORMAT).content();
	}

	public Completion complete(String systemPrompt, String userPrompt, Map<String, Object> responseFormat) {
		Instant start = Instant.now();
		try {
			Completion result = callChatCompletionApi(systemPrompt, userPrompt, responseFormat);
			openAiMetrics.recordChatCompletionCall(Duration.between(start, Instant.now()), true);
			return result;
		} catch (AnalysisUnavailableException e) {
			openAiMetrics.recordChatCompletionCall(Duration.between(start, Instant.now()), false);
			// The message is one of this class's own fixed diagnostics (at most a
			// status code) - never the request, the response body or the key.
			log.warn("OpenAI chat completion call failed. Reason: {}", e.getMessage());
			throw e;
		}
	}

	private Completion callChatCompletionApi(String systemPrompt, String userPrompt,
			Map<String, Object> responseFormat) {
		if (baseUrl == null || baseUrl.isBlank()) {
			throw new AnalysisUnavailableException("Chat completion API base URL is not configured");
		}
		if (!ProviderCredentials.isValidBaseUrl(baseUrl)) {
			throw new AnalysisUnavailableException("Chat completion API base URL is not a valid URL");
		}
		if (keyProblem == ProviderCredentials.Problem.MISSING) {
			throw new AnalysisUnavailableException("Chat completion API key is not configured");
		}
		if (keyProblem == ProviderCredentials.Problem.MALFORMED) {
			throw new AnalysisUnavailableException(
					"Chat completion API key is malformed: it must be a single token of printable ASCII characters");
		}
		String requestJson;
		String responseFormatJson;
		try {
			responseFormatJson = objectMapper.writeValueAsString(responseFormat);
			Map<String, Object> requestBody = new LinkedHashMap<>();
			requestBody.put("model", model);
			requestBody.put("messages", List.of(
					Map.of("role", "system", "content", systemPrompt),
					Map.of("role", "user", "content", userPrompt)));
			requestBody.put("response_format", responseFormat);
			if (!"none".equals(outputTokenParameter)) {
				requestBody.put(outputTokenParameter, maxOutputTokens);
			}
			requestJson = objectMapper.writeValueAsString(requestBody);
		} catch (IOException e) {
			throw new AnalysisUnavailableException("Chat completion request could not be serialised", e);
		}

		long inputUpperBound = TokenEstimates.chatInputUpperBound(List.of(systemPrompt, userPrompt), responseFormatJson);
		if (inputUpperBound > maxInputTokens) {
			throw new AnalysisUnavailableException("Chat completion input exceeds the configured limit");
		}

		ProviderRequestExecutor.Response response;
		try {
			response = executor.post(
					new ProviderBudgetGuard.Call(ProviderBudgetGuard.Kind.CHAT, model, baseUrl, inputUpperBound,
							maxOutputTokens),
					URI.create(baseUrl + "/chat/completions"), apiKey, requestJson, settings);
		} catch (ProviderRequestExecutor.ProviderCallException e) {
			throw new AnalysisUnavailableException(e.getMessage(), e);
		}

		if (response.status() != 200) {
			response.reservation().settleUnknown();
			throw new AnalysisUnavailableException("Chat completion API returned status " + response.status());
		}
		JsonNode root;
		try {
			root = objectMapper.readTree(response.body());
		} catch (IOException e) {
			response.reservation().settleUnknown();
			// Not the cause: a parser's message can quote the provider's body.
			throw new AnalysisUnavailableException("Chat completion API returned an unparseable response");
		}
		JsonNode usage = root.path("usage");
		Long inputTokens = usage.path("prompt_tokens").canConvertToLong() ? usage.path("prompt_tokens").asLong() : null;
		Long outputTokens = usage.path("completion_tokens").canConvertToLong()
				? usage.path("completion_tokens").asLong() : null;
		if (inputTokens != null && outputTokens != null) {
			response.reservation().settle(inputTokens, outputTokens);
		} else {
			response.reservation().settleUnknown();
		}

		String returnedModel = root.path("model").asText("");
		if (returnedModel.isEmpty() ? budgetGuard.enforcing() : !returnedModel.startsWith(model)) {
			throw new AnalysisUnavailableException("Chat completion API answered with an unexpected model");
		}
		String finishReason = root.at("/choices/0/finish_reason").asText("");
		if (finishReason.isEmpty() ? budgetGuard.enforcing() : !"stop".equals(finishReason)) {
			String reason = finishReason.isEmpty() ? "no finish reason"
					: finishReason.matches("[a-z_]{1,32}") ? finishReason : "unexpected finish reason";
			throw new AnalysisUnavailableException("Chat completion did not finish normally (" + reason + ")");
		}
		JsonNode contentNode = root.at("/choices/0/message/content");
		if (!contentNode.isTextual() || contentNode.asText().isBlank()) {
			throw new AnalysisUnavailableException("Chat completion API response did not contain a message");
		}
		return new Completion(contentNode.asText(), inputTokens, outputTokens);
	}

}
