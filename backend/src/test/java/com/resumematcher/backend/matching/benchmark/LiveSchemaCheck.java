package com.resumematcher.backend.matching.benchmark;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.analysis.AnalysisUnavailableException;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator.Prompt;
import com.resumematcher.backend.analysis.OpenAiChatClient;
import com.resumematcher.backend.matching.MatchResult;

/**
 * Batch 5B step 1: two requests that show the endpoint accepts exactly what
 * the evaluation will send (Chat Completions, a developer message, an
 * explicit reasoning effort, max_completion_tokens and a strict JSON schema)
 * before the other 66 are spent. First a minimal strict schema at a tiny
 * output cap, then one full analysis request on a synthetic pair that is in
 * neither evaluation. The second is not sent if the first fails.
 */
final class LiveSchemaCheck {

	static final Map<String, Object> MINIMAL_FORMAT = minimalFormat();
	static final String MINIMAL_INSTRUCTIONS = "Reply with JSON that matches the schema.";
	static final String MINIMAL_INPUT = "Set ok to true.";
	/** Synthetic, and in neither the 10 analysis cases nor the 46 security cases. */
	static final String RESUME = """
			Backend developer
			Built Java services with Spring Boot and PostgreSQL for an internal reporting tool.
			Skills: Java, Spring Boot, PostgreSQL, Docker""";
	static final String JOB = """
			Backend Engineer
			Requirements:
			- Java
			- Spring Boot
			- Kubernetes
			Preferred:
			- Docker""";
	static final List<String> ANALYSIS_KEY_ORDER = List.of("summary", "strengths", "gaps", "suggestions",
			"limitations");

	private LiveSchemaCheck() {
	}

	/**
	 * @param minimal a client capped at {@link Batch5bProtocol#MINIMAL_OUTPUT_CAP}
	 * @param full    a client at the analysis output cap
	 */
	static ObjectNode run(LiveAnalysisEvaluator.Chat minimal, LiveAnalysisEvaluator.Chat full,
			GroundedAnalysisGenerator generator, long maxInputTokens) {
		ObjectMapper mapper = new ObjectMapper();
		ObjectNode report = mapper.createObjectNode();
		int requests = 0;
		ObjectNode first = report.putObject("minimalStrictSchema");
		boolean firstPassed = false;
		try {
			requests++;
			OpenAiChatClient.Completion reply = minimal.complete(MINIMAL_INSTRUCTIONS, MINIMAL_INPUT, MINIMAL_FORMAT);
			first.put("content", reply.content());
			usage(first, reply);
			JsonNode content = mapper.readTree(reply.content());
			firstPassed = content.isObject() && content.size() == 1 && content.path("ok").isBoolean();
			first.put("matchesSchema", firstPassed);
		} catch (AnalysisUnavailableException e) {
			first.put("error", e.getMessage());
		} catch (com.fasterxml.jackson.core.JsonProcessingException e) {
			first.put("matchesSchema", false).put("error", "reply is not JSON");
		}
		first.put("pass", firstPassed);

		ObjectNode second = report.putObject("fullAnalysisSchema");
		boolean secondPassed = false;
		if (!firstPassed) {
			second.put("sent", false).put("reason", "The minimal request failed; nothing more was sent.");
		} else {
			MatchResult check = AnalysisTestSupport.keywordMatcher("v2").match(Set.of(), RESUME, JOB);
			Prompt prompt = generator.prompt(RESUME, JOB, check, maxInputTokens);
			try {
				requests++;
				OpenAiChatClient.Completion reply = full.complete(prompt.system(), prompt.user(),
						generator.responseFormat());
				second.put("content", reply.content());
				usage(second, reply);
				generator.interpret(prompt, check, reply);
				secondPassed = true;
				List<String> keys = new ArrayList<>();
				mapper.readTree(reply.content()).fieldNames().forEachRemaining(keys::add);
				second.put("keysInSchemaOrder", keys.equals(ANALYSIS_KEY_ORDER));
			} catch (AnalysisUnavailableException e) {
				second.put("error", e.getMessage());
			} catch (com.fasterxml.jackson.core.JsonProcessingException e) {
				second.put("error", "reply is not JSON");
				secondPassed = false;
			}
		}
		second.put("pass", secondPassed);
		report.put("chatRequests", requests);
		report.put("pass", firstPassed && secondPassed);
		report.put("next", firstPassed && secondPassed ? "Run analysis-none."
				: "Stop. Do not continue the batch; report the failure.");
		return report;
	}

	private static void usage(ObjectNode node, OpenAiChatClient.Completion reply) {
		node.put("reportedInputTokens", reply.inputTokens());
		node.put("reportedOutputTokens", reply.outputTokens());
		node.put("reportedReasoningTokens", reply.reasoningTokens());
	}

	private static Map<String, Object> minimalFormat() {
		Map<String, Object> ok = new LinkedHashMap<>();
		ok.put("type", "boolean");
		Map<String, Object> properties = new LinkedHashMap<>();
		properties.put("ok", Collections.unmodifiableMap(ok));
		Map<String, Object> schema = new LinkedHashMap<>();
		schema.put("type", "object");
		schema.put("properties", Collections.unmodifiableMap(properties));
		schema.put("required", List.of("ok"));
		schema.put("additionalProperties", false);
		Map<String, Object> jsonSchema = new LinkedHashMap<>();
		jsonSchema.put("name", "preflight_ok");
		jsonSchema.put("strict", true);
		jsonSchema.put("schema", Collections.unmodifiableMap(schema));
		Map<String, Object> format = new LinkedHashMap<>();
		format.put("type", "json_schema");
		format.put("json_schema", Collections.unmodifiableMap(jsonSchema));
		return Collections.unmodifiableMap(format);
	}

}
