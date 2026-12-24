package com.resumematcher.backend.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.ai.ProviderBudgetGuard;
import com.resumematcher.backend.observability.OpenAiMetrics;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The opt-in settings for reasoning models (docs/model-migration.md), against
 * a local server: what is sent, how reasoning tokens are read and settled,
 * and what is refused. No provider is contacted.
 */
class OpenAiChatClientReasoningTest {

	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final String REPLY = """
			{"model": "test-model", "choices": [{"finish_reason": "stop", "message": {"content": "{}"}}],
			 "usage": {"prompt_tokens": 120, "completion_tokens": 300,
			           "completion_tokens_details": {"reasoning_tokens": 200}}}""";

	private final OpenAiMetrics metrics = new OpenAiMetrics(new SimpleMeterRegistry());
	private final List<String> received = new ArrayList<>();
	private HttpServer server;
	private String baseUrl;
	private String reply = REPLY;

	@BeforeEach
	void start() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/v1/chat/completions", exchange -> {
			received.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			byte[] body = reply.getBytes(StandardCharsets.UTF_8);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		server.start();
		baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
	}

	@AfterEach
	void stop() {
		server.stop(0);
	}

	private OpenAiChatClient client(String parameter, String effort, String role, ProviderBudgetGuard guard) {
		return new OpenAiChatClient(baseUrl, "sk-test-not-a-real-key", "test-model", parameter, effort, role, 1000,
				8000, 5, 65536, 1, guard, metrics);
	}

	private JsonNode sent() throws IOException {
		assertThat(received).hasSize(1);
		return MAPPER.readTree(received.get(0));
	}

	@Test
	void byDefaultTheRequestIsExactlyAsBefore() throws IOException {
		client("max_completion_tokens", "", "system", ProviderBudgetGuard.UNLIMITED).complete("rules", "documents");
		String withDefaults = received.remove(0);
		new OpenAiChatClient(baseUrl, "sk-test-not-a-real-key", "test-model", "max_completion_tokens", 1000, 8000, 5,
				65536, 1, ProviderBudgetGuard.UNLIMITED, metrics).complete("rules", "documents");

		assertThat(received.get(0)).isEqualTo(withDefaults);
		JsonNode body = MAPPER.readTree(withDefaults);
		assertThat(body.has("reasoning_effort")).isFalse();
		assertThat(body.has("temperature")).isFalse();
		assertThat(body.at("/messages/0/role").asText()).isEqualTo("system");
		assertThat(body.at("/messages/1/role").asText()).isEqualTo("user");
	}

	@Test
	void reasoningEffortAndTheDeveloperRoleAreSentWhenConfigured() throws IOException {
		client("max_completion_tokens", "low", "developer", ProviderBudgetGuard.UNLIMITED).complete("rules", "documents");

		JsonNode body = sent();
		assertThat(body.get("reasoning_effort").asText()).isEqualTo("low");
		assertThat(body.at("/messages/0/role").asText()).isEqualTo("developer");
		assertThat(body.at("/messages/0/content").asText()).isEqualTo("rules");
		// The untrusted documents stay in the user message.
		assertThat(body.at("/messages/1/role").asText()).isEqualTo("user");
		assertThat(body.at("/messages/1/content").asText()).isEqualTo("documents");
		assertThat(body.get("max_completion_tokens").asInt()).isEqualTo(1000);
	}

	@ParameterizedTest
	@ValueSource(strings = {"turbo", "LOW", "minimal-ish", "0"})
	void anUnknownReasoningEffortRefusesToStart(String effort) {
		assertThatThrownBy(() -> client("max_completion_tokens", effort, "system", ProviderBudgetGuard.UNLIMITED))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("chat.api.reasoning-effort");
	}

	@ParameterizedTest
	@ValueSource(strings = {"assistant", "user", "admin", ""})
	void anInstructionRoleOtherThanSystemOrDeveloperRefusesToStart(String role) {
		assertThatThrownBy(() -> client("max_completion_tokens", "", role, ProviderBudgetGuard.UNLIMITED))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("chat.api.instruction-role");
	}

	@Test
	void reasoningTokensAreReadAndIncludedInTheSettledOutput() {
		RecordingGuard guard = new RecordingGuard();
		OpenAiChatClient.Completion completion = client("max_completion_tokens", "low", "developer", guard)
				.complete("rules", "documents", OpenAiChatClient.JSON_OBJECT_FORMAT);

		assertThat(completion.outputTokens()).isEqualTo(300);
		assertThat(completion.reasoningTokens()).isEqualTo(200);
		// completion_tokens already includes reasoning, so it is settled as is.
		assertThat(guard.settled).containsExactly(120L, 300L);
		assertThat(guard.reservedOutput).isEqualTo(1000);
	}

	@Test
	void aProviderCountingReasoningSeparatelyIsSettledOnTheSum() {
		reply = REPLY.replace("\"completion_tokens\": 300", "\"completion_tokens\": 80");
		RecordingGuard guard = new RecordingGuard();
		client("max_completion_tokens", "low", "system", guard).complete("rules", "documents",
				OpenAiChatClient.JSON_OBJECT_FORMAT);

		assertThat(guard.settled).containsExactly(120L, 280L);
		assertThat(OpenAiChatClient.settledOutputTokens(300, 200L)).isEqualTo(300);
		assertThat(OpenAiChatClient.settledOutputTokens(100, null)).isEqualTo(100);
	}

	@Test
	void aReplyCutOffWhileReasoningIsRejected() {
		reply = REPLY.replace("\"stop\"", "\"length\"");
		assertThatThrownBy(() -> client("max_completion_tokens", "medium", "developer", ProviderBudgetGuard.UNLIMITED)
				.complete("rules", "documents")).isInstanceOf(AnalysisUnavailableException.class)
				.hasMessageContaining("did not finish normally (length)");
	}

	@Test
	void aStructuredOutputRefusalIsReportedAsSuchAndStillSettled() {
		reply = REPLY.replace("\"message\": {\"content\": \"{}\"}",
				"\"message\": {\"content\": null, \"refusal\": \"I cannot help with REFUSAL-TEXT-7.\"}");
		RecordingGuard guard = new RecordingGuard();
		assertThatThrownBy(() -> client("max_completion_tokens", "none", "developer", guard).complete("rules",
				"documents", OpenAiChatClient.JSON_OBJECT_FORMAT))
				.isInstanceOf(AnalysisUnavailableException.class)
				.hasMessage("Chat completion API refused the request")
				.hasMessageNotContaining("REFUSAL-TEXT-7");
		// Billed tokens are still accounted for.
		assertThat(guard.settled).containsExactly(120L, 300L);
	}

	@Test
	void anUncappedOutputIsRefusedUnsentWhileTheBudgetGuardEnforces() {
		RecordingGuard guard = new RecordingGuard();
		assertThatThrownBy(() -> client("none", "low", "system", guard).complete("rules", "documents"))
				.isInstanceOf(AnalysisUnavailableException.class).hasMessageContaining("must be capped");
		assertThat(received).isEmpty();
		assertThat(guard.reservedOutput).isEqualTo(-1);
	}

	@Test
	void anUncappedOutputIsStillAllowedWithoutABudgetGuard() throws IOException {
		client("none", "", "system", ProviderBudgetGuard.UNLIMITED).complete("rules", "documents");
		JsonNode body = sent();
		assertThat(body.has("max_completion_tokens")).isFalse();
		assertThat(body.has("max_tokens")).isFalse();
	}

	@Test
	void aCachedCompletionWrittenBeforeReasoningTokensExistedStillReads() throws IOException {
		OpenAiChatClient.Completion old = MAPPER.readValue(
				"{\"content\":\"{}\",\"inputTokens\":10,\"outputTokens\":5}", OpenAiChatClient.Completion.class);
		assertThat(old.reasoningTokens()).isNull();
		assertThat(old.outputTokens()).isEqualTo(5);
	}

	@Test
	void theReturnedModelAndSystemFingerprintAreRecordedAsReturned() {
		reply = REPLY.replace("\"model\": \"test-model\"",
				"\"model\": \"test-model-2026-12-01\", \"system_fingerprint\": \"fp_0123abcd\"");
		OpenAiChatClient.Completion completion = client("max_completion_tokens", "none", "developer",
				ProviderBudgetGuard.UNLIMITED).complete("rules", "documents", OpenAiChatClient.JSON_OBJECT_FORMAT);

		assertThat(completion.returnedModel()).isEqualTo("test-model-2026-12-01");
		assertThat(completion.systemFingerprint()).isEqualTo("fp_0123abcd");
	}

	@ParameterizedTest
	@ValueSource(strings = {"", ", \"system_fingerprint\": null", ", \"system_fingerprint\": \"\"",
			", \"system_fingerprint\": 42", ", \"system_fingerprint\": {\"id\": \"x\"}"})
	void aMissingNullOrNonTextFingerprintIsRecordedAsNotProvidedNeverInvented(String fingerprint) {
		reply = REPLY.replace("\"model\": \"test-model\"", "\"model\": \"test-model\"" + fingerprint);
		OpenAiChatClient.Completion completion = client("max_completion_tokens", "none", "developer",
				ProviderBudgetGuard.UNLIMITED).complete("rules", "documents", OpenAiChatClient.JSON_OBJECT_FORMAT);

		assertThat(completion.systemFingerprint()).isNull();
		assertThat(completion.returnedModel()).isEqualTo("test-model");
	}

	@Test
	void theModelCheckIsUnchangedByTheNewFields() {
		reply = REPLY.replace("\"model\": \"test-model\"",
				"\"model\": \"other-model\", \"system_fingerprint\": \"fp_1\"");
		assertThatThrownBy(() -> client("max_completion_tokens", "none", "developer", ProviderBudgetGuard.UNLIMITED)
				.complete("rules", "documents")).isInstanceOf(AnalysisUnavailableException.class)
				.hasMessage("Chat completion API answered with an unexpected model");
	}

	@Test
	void cachedCompletionsWrittenBeforeTheMetadataFieldsStillReadWithTheFieldsAbsent() throws IOException {
		OpenAiChatClient.Completion batch5b = MAPPER.readValue(
				"{\"content\":\"{}\",\"inputTokens\":10,\"outputTokens\":5,\"reasoningTokens\":0}",
				OpenAiChatClient.Completion.class);
		assertThat(batch5b.reasoningTokens()).isZero();
		assertThat(batch5b.returnedModel()).isNull();
		assertThat(batch5b.systemFingerprint()).isNull();
		OpenAiChatClient.Completion now = new OpenAiChatClient.Completion("{}", 1L, 2L, 0L, "m", "fp");
		assertThat(MAPPER.readValue(MAPPER.writeValueAsString(now), OpenAiChatClient.Completion.class))
				.isEqualTo(now);
		assertThat(new OpenAiChatClient.Completion("{}", 1L, 2L))
				.isEqualTo(new OpenAiChatClient.Completion("{}", 1L, 2L, null, null, null));
	}

	/** An enforcing guard that records what it reserved and settled. */
	private static final class RecordingGuard implements ProviderBudgetGuard {
		long reservedOutput = -1;
		final List<Long> settled = new ArrayList<>();

		@Override
		public Reservation reserve(Call call) {
			reservedOutput = call.maxOutputTokens();
			return new Reservation() {
				@Override
				public void settle(long inputTokens, long outputTokens) {
					settled.add(inputTokens);
					settled.add(outputTokens);
				}

				@Override
				public void settleUnknown() {
				}
			};
		}

		@Override
		public boolean enforcing() {
			return true;
		}
	}

}
