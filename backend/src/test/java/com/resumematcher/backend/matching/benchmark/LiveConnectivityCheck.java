package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Supplier;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.ai.BudgetExceededException;
import com.resumematcher.backend.ai.LedgerBudgetGuard;
import com.resumematcher.backend.ai.ProviderBudgetGuard;
import com.resumematcher.backend.analysis.AnalysisUnavailableException;
import com.resumematcher.backend.analysis.OpenAiChatClient;
import com.resumematcher.backend.matching.EmbeddingException;
import com.resumematcher.backend.matching.OpenAiCompatibleEmbeddingClient;
import com.resumematcher.backend.observability.OpenAiMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * The smallest live (paid) check of both endpoints, run before any
 * evaluation: one embedding of a short synthetic phrase, then one chat
 * completion in the {@code json_object} format and one in the strict
 * {@code json_schema} format, each with a 32-token output cap. It uses the
 * same properties file, key file and ledger as the evaluations and the
 * production clients, so their model-identity, finish-reason, vector and
 * size checks apply. It stops at the first failure rather than spending more.
 *
 * <p>Its name keeps it out of every ordinary test run, and without
 * {@code -Drjm.live.config} it does nothing:
 *
 * <pre>
 * ./mvnw test -Dtest=LiveConnectivityCheck -Drjm.live.config=/absolute/path/live.properties
 * </pre>
 */
class LiveConnectivityCheck {

	static final int CHAT_OUTPUT_CAP = 32;
	static final String EMBEDDING_TEXT = "Backend developer: Java, Spring Boot and MySQL.";
	static final String SYSTEM = "You are a connectivity check. Reply with JSON only.";
	static final String USER = "Return the JSON object {\"ok\": true} and nothing else.";
	static final Map<String, Object> JSON_SCHEMA_FORMAT = Map.of("type", "json_schema", "json_schema", Map.of(
			"name", "connectivity_check", "strict", true, "schema", Map.of("type", "object",
					"properties", Map.of("ok", Map.of("type", "boolean")), "required", List.of("ok"),
					"additionalProperties", false)));

	private final ObjectMapper mapper = new ObjectMapper();

	@Test
	void check() throws IOException {
		String configPath = System.getProperty("rjm.live.config", "");
		Assumptions.assumeTrue(!configPath.isBlank(),
				"Live checks run only with -Drjm.live.config=<absolute path to a live properties file>");
		Path root = Path.of("..").toAbsolutePath().normalize();
		LiveEvaluationConfig config = LiveEvaluationConfig.load(Path.of(configPath), root);
		LiveEvaluationConfig.loadForAnalysis(Path.of(configPath), root).withoutProtocol();
		ProviderBudgetGuard guard = config.budgetGuard();
		if (!(guard instanceof LedgerBudgetGuard ledger)) {
			throw new IllegalStateException("A live check needs the ledger budget guard");
		}
		String key = config.readKey();
		OpenAiCompatibleEmbeddingClient embeddings = new OpenAiCompatibleEmbeddingClient(config.baseUrl(), key,
				config.model(), config.maxInputTokens(), config.dimensions(), 20, 4 * 1024 * 1024,
				config.maxAttempts(), guard, new OpenAiMetrics(new SimpleMeterRegistry()));
		OpenAiChatClient chat = new OpenAiChatClient(config.chatBaseUrl(), key, config.chatModel(),
				config.chatOutputTokenParameter(), config.chatReasoningEffort(), config.chatInstructionRole(),
				CHAT_OUTPUT_CAP, config.chatMaxInputTokens(), 30, 65536,
				config.maxAttempts(), guard, new OpenAiMetrics(new SimpleMeterRegistry()));

		ObjectNode report = mapper.createObjectNode();
		report.put("providerKind", "LIVE");
		report.put("embeddingModel", config.model());
		report.put("chatModel", config.chatModel());
		report.put("maxAttemptsPerRequest", config.maxAttempts());
		report.put("modelIdentityCheck",
				"Enforced by the production clients: a reply whose model does not start with the requested one,"
						+ " or that names no model, is rejected.");
		report.set("ledgerTotalsBefore", mapper.valueToTree(ledger.totals()));
		ObjectNode steps = report.putObject("steps");

		boolean ok = step(steps, "embedding", ledger, () -> {
			float[] vector = embeddings.embed(EMBEDDING_TEXT);
			double norm = 0;
			boolean finite = true;
			for (float v : vector) {
				finite &= Float.isFinite(v);
				norm += (double) v * v;
			}
			ObjectNode result = mapper.createObjectNode();
			result.put("dimensions", vector.length).put("expectedDimensions", config.dimensions());
			result.put("allFinite", finite).put("l2Norm", Math.round(Math.sqrt(norm) * 10_000) / 10_000.0);
			result.put("timeoutSeconds", 20);
			result.put("passed", vector.length == config.dimensions() && finite && norm > 0);
			return result;
		});
		ok = ok && step(steps, "chatJsonObject", ledger,
				() -> chatResult(chat.complete(SYSTEM, USER, Map.of("type", "json_object"))));
		ok = ok && step(steps, "chatJsonSchemaStrict", ledger,
				() -> chatResult(chat.complete(SYSTEM, USER, JSON_SCHEMA_FORMAT)));
		report.put("allPassed", ok);
		report.set("ledgerTotalsAfter", mapper.valueToTree(ledger.totals()));
		report.set("ledgerLimits", mapper.valueToTree(ledger.limits()));

		Path out = Path.of("target", "matching-benchmark", "live-connectivity-report.json");
		Files.createDirectories(out.getParent());
		mapper.copy().enable(SerializationFeature.INDENT_OUTPUT).writeValue(out.toFile(), report);
	}

	private ObjectNode chatResult(OpenAiChatClient.Completion completion) {
		ObjectNode result = mapper.createObjectNode();
		boolean parsed;
		boolean okTrue;
		try {
			JsonNode content = mapper.readTree(completion.content());
			parsed = content.isObject();
			okTrue = content.path("ok").isBoolean() && content.path("ok").asBoolean()
					&& content.size() == 1;
		} catch (IOException e) {
			parsed = false;
			okTrue = false;
		}
		result.put("contentIsJsonObject", parsed).put("contentIsExactlyOkTrue", okTrue);
		result.put("reportedInputTokens", completion.inputTokens());
		result.put("reportedOutputTokens", completion.outputTokens());
		result.put("outputCap", CHAT_OUTPUT_CAP).put("timeoutSeconds", 30);
		result.put("withinOutputCap", completion.outputTokens() != null && completion.outputTokens() <= CHAT_OUTPUT_CAP);
		result.put("finishReason", "stop (the client rejects any other)");
		result.put("passed", parsed && okTrue && completion.inputTokens() != null
				&& completion.outputTokens() != null && completion.outputTokens() <= CHAT_OUTPUT_CAP);
		return result;
	}

	/** Runs one step; records its result, latency and ledger change, and whether to go on. */
	private boolean step(ObjectNode steps, String name, LedgerBudgetGuard ledger, Supplier<ObjectNode> body) {
		LedgerBudgetGuard.Totals before = ledger.totals();
		long start = System.nanoTime();
		ObjectNode result;
		try {
			result = body.get();
		} catch (EmbeddingException | AnalysisUnavailableException | BudgetExceededException e) {
			// These carry only fixed diagnostics (at most a status code).
			result = mapper.createObjectNode().put("passed", false).put("failure", e.getMessage());
		} catch (RuntimeException e) {
			// Anything else may quote its input (a header value, say): keep only the type.
			result = mapper.createObjectNode().put("passed", false).put("failure", e.getClass().getSimpleName());
		}
		result.put("latencyMs", (System.nanoTime() - start) / 1_000_000);
		LedgerBudgetGuard.Totals after = ledger.totals();
		result.put("ledgerAttemptsAdded", after.totalRequests() - before.totalRequests());
		result.put("ledgerUnsettledAdded", after.unsettledRequests() - before.unsettledRequests());
		result.put("ledgerEmbeddingInputTokensAdded", after.embeddingInputTokens() - before.embeddingInputTokens());
		result.put("ledgerChatInputTokensAdded", after.chatInputTokens() - before.chatInputTokens());
		result.put("ledgerChatOutputTokensAdded", after.chatOutputTokens() - before.chatOutputTokens());
		result.put("ledgerCostMicroUsdAdded", after.costMicroUsd() - before.costMicroUsd());
		steps.set(name, result);
		return result.path("passed").asBoolean();
	}

}
