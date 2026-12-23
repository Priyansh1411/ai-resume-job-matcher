package com.resumematcher.backend.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigDecimal;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.analysis.AnalysisUnavailableException;
import com.resumematcher.backend.analysis.OpenAiChatClient;
import com.resumematcher.backend.matching.EmbeddingException;
import com.resumematcher.backend.matching.OpenAiCompatibleEmbeddingClient;
import com.resumematcher.backend.observability.OpenAiMetrics;
import com.sun.net.httpserver.HttpServer;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Offline tests of the request/response safeguards of both provider clients,
 * against a scripted local HTTP server. Nothing here is a model.
 */
class ProviderClientSafeguardsTest {

	private record Scripted(int status, String body, long delayMillis) {
	}

	private static final String OK_CHAT = "{\"model\":\"chat-model-2026-01-01\",\"choices\":[{\"finish_reason\":\"stop\","
			+ "\"message\":{\"content\":\"{\\\"strengths\\\":[],\\\"gaps\\\":[],\\\"suggestions\\\":[]}\"}}],"
			+ "\"usage\":{\"prompt_tokens\":120,\"completion_tokens\":30}}";

	@TempDir
	Path dir;

	private HttpServer server;
	private String baseUrl;
	private final Deque<Scripted> script = new ArrayDeque<>();
	private final List<String> requestBodies = new CopyOnWriteArrayList<>();
	private final OpenAiMetrics metrics = new OpenAiMetrics(new SimpleMeterRegistry());
	private final ObjectMapper mapper = new ObjectMapper();

	@BeforeEach
	void start() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			requestBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
			Scripted next;
			synchronized (script) {
				next = script.isEmpty() ? new Scripted(500, "{}", 0) : script.poll();
			}
			if (next.delayMillis() > 0) {
				try {
					Thread.sleep(next.delayMillis());
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
			byte[] bytes = next.body().getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(next.status(), bytes.length);
			try (OutputStream out = exchange.getResponseBody()) {
				out.write(bytes);
			}
		});
		server.setExecutor(java.util.concurrent.Executors.newCachedThreadPool());
		server.start();
		baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
	}

	@AfterEach
	void stop() {
		server.stop(0);
	}

	private void respond(int status, String body) {
		script.add(new Scripted(status, body, 0));
	}

	private LedgerBudgetGuard ledger(long maxChatRequests, long maxTotal) {
		return new LedgerBudgetGuard(dir.resolve("ledger.json"),
				new LedgerBudgetGuard.Limits(100, 50_000, maxChatRequests, 60_000, 30_000, maxTotal, 100_000),
				Map.of("chat-model", new LedgerBudgetGuard.Price(new BigDecimal("0.15"), new BigDecimal("0.60")),
						"embed-model", new LedgerBudgetGuard.Price(new BigDecimal("0.02"), BigDecimal.ZERO)),
				Set.of(baseUrl));
	}

	private OpenAiChatClient chat(String parameter, ProviderBudgetGuard guard, int attempts, int timeoutSeconds,
			int maxResponseBytes) {
		return new OpenAiChatClient(baseUrl, "sk-test-not-a-real-key", "chat-model", parameter, 1000, 8000,
				timeoutSeconds, maxResponseBytes, attempts, guard, metrics);
	}

	private OpenAiChatClient chat() {
		return chat("max_completion_tokens", ProviderBudgetGuard.UNLIMITED, 2, 5, 65536);
	}

	private OpenAiCompatibleEmbeddingClient embeddings(int dimensions, ProviderBudgetGuard guard) {
		return new OpenAiCompatibleEmbeddingClient(baseUrl, "sk-test-not-a-real-key", "embed-model", 4000, dimensions,
				5, 4_194_304, 2, guard, metrics);
	}

	@Test
	void capsOutputWithMaxCompletionTokensByDefault() throws Exception {
		respond(200, OK_CHAT);
		chat().complete("system", "user");
		JsonNode sent = mapper.readTree(requestBodies.get(0));
		assertThat(sent.get("max_completion_tokens").asInt()).isEqualTo(1000);
		assertThat(sent.has("max_tokens")).isFalse();
	}

	@Test
	void usesTheConfiguredParameterForOtherCompatibleProviders() throws Exception {
		respond(200, OK_CHAT);
		respond(200, OK_CHAT);
		chat("max_tokens", ProviderBudgetGuard.UNLIMITED, 1, 5, 65536).complete("s", "u");
		chat("none", ProviderBudgetGuard.UNLIMITED, 1, 5, 65536).complete("s", "u");
		assertThat(mapper.readTree(requestBodies.get(0)).get("max_tokens").asInt()).isEqualTo(1000);
		JsonNode none = mapper.readTree(requestBodies.get(1));
		assertThat(none.has("max_tokens") || none.has("max_completion_tokens")).isFalse();
	}

	@Test
	void rejectsAReplyCutOffAtTheOutputCap() {
		respond(200, OK_CHAT.replace("\"stop\"", "\"length\""));
		assertThatThrownBy(() -> chat().complete("s", "u")).isInstanceOf(AnalysisUnavailableException.class)
				.hasMessageContaining("length");
	}

	@Test
	void rejectsAReplyFromAnUnexpectedModel() {
		respond(200, OK_CHAT.replace("chat-model-2026-01-01", "some-other-model"));
		assertThatThrownBy(() -> chat().complete("s", "u")).hasMessageContaining("unexpected model");
	}

	@Test
	void refusesOversizedInputWithoutSendingAnything() {
		assertThatThrownBy(() -> chat().complete("s", "x".repeat(9000)))
				.isInstanceOf(AnalysisUnavailableException.class).hasMessageContaining("input exceeds");
		assertThat(requestBodies).isEmpty();
	}

	@Test
	void recordsReportedUsageAndStopsWhenTheBudgetIsSpent() {
		LedgerBudgetGuard guard = ledger(1, 130);
		respond(200, OK_CHAT);
		chat("max_completion_tokens", guard, 1, 5, 65536).complete("s", "u");
		assertThat(guard.totals().chatInputTokens()).isEqualTo(120);
		assertThat(guard.totals().chatOutputTokens()).isEqualTo(30);

		assertThatThrownBy(() -> chat("max_completion_tokens", guard, 1, 5, 65536).complete("s", "u"))
				.isInstanceOf(AnalysisUnavailableException.class).hasMessageContaining("chat request limit");
		assertThat(requestBodies).hasSize(1);
	}

	@Test
	void retriesOnlyExplicitServerErrorsAndCountsEveryAttempt() {
		LedgerBudgetGuard guard = ledger(30, 130);
		respond(503, "{}");
		respond(200, OK_CHAT);
		chat("max_completion_tokens", guard, 2, 5, 65536).complete("s", "u");
		assertThat(requestBodies).hasSize(2);
		assertThat(guard.totals().chatRequests()).isEqualTo(2);

		for (int status : new int[] { 400, 401, 403, 429 }) {
			requestBodies.clear();
			respond(status, "{\"error\":{\"message\":\"secret detail\"}}");
			assertThatThrownBy(() -> chat("max_completion_tokens", guard, 2, 5, 65536).complete("s", "u"))
					.hasMessage("Chat completion API returned status " + status);
			assertThat(requestBodies).as("status %d is not retried", status).hasSize(1);
		}
	}

	@Test
	void neverRetriesATimeoutBecauseThePromptMayHaveBeenProcessed() {
		LedgerBudgetGuard guard = ledger(30, 130);
		script.add(new Scripted(200, OK_CHAT, 2500));
		assertThatThrownBy(() -> chat("max_completion_tokens", guard, 3, 1, 65536).complete("s", "u"))
				.hasMessageContaining("timed out");
		assertThat(requestBodies).hasSize(1);
		assertThat(guard.totals().unsettledRequests()).isEqualTo(1);
	}

	@Test
	void boundsTheWholeExchangeNotJustTheWaitForHeaders() throws Exception {
		server.createContext("/v1/trickle", exchange -> {
			exchange.getRequestBody().readAllBytes();
			exchange.sendResponseHeaders(200, 0);
			OutputStream out = exchange.getResponseBody();
			out.write("{\"choices\":".getBytes(StandardCharsets.UTF_8));
			out.flush();
			try {
				Thread.sleep(4000);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			out.close();
		});
		ProviderRequestExecutor executor =
				new ProviderRequestExecutor(java.time.Duration.ofSeconds(1), ProviderBudgetGuard.UNLIMITED);
		ProviderRequestExecutor.Settings settings = new ProviderRequestExecutor.Settings(3,
				java.time.Duration.ofSeconds(1), 65536, java.time.Duration.ZERO);
		long started = System.nanoTime();
		assertThatThrownBy(() -> executor.post(
				new ProviderBudgetGuard.Call(ProviderBudgetGuard.Kind.CHAT, "chat-model", baseUrl, 10, 10),
				java.net.URI.create(baseUrl + "/trickle"), "k", "{}", settings)).hasMessageContaining("timed out");
		assertThat(java.time.Duration.ofNanos(System.nanoTime() - started)).isLessThan(java.time.Duration.ofSeconds(3));
	}

	@Test
	void retriesAConnectionThatWasNeverEstablishedWithinTheBound() throws Exception {
		int closedPort;
		try (ServerSocket socket = new ServerSocket(0)) {
			closedPort = socket.getLocalPort();
		}
		String unreachable = "http://127.0.0.1:" + closedPort + "/v1";
		LedgerBudgetGuard guard = new LedgerBudgetGuard(dir.resolve("connect.json"),
				new LedgerBudgetGuard.Limits(100, 50_000, 30, 60_000, 30_000, 130, 100_000),
				Map.of("chat-model", new LedgerBudgetGuard.Price(BigDecimal.ONE, BigDecimal.ONE)), Set.of(unreachable));
		OpenAiChatClient client = new OpenAiChatClient(unreachable, "k", "chat-model", "max_completion_tokens", 1000,
				8000, 5, 65536, 3, guard, metrics);
		assertThatThrownBy(() -> client.complete("s", "u")).hasMessageContaining("connect");
		assertThat(guard.totals().chatRequests()).isEqualTo(3);
	}

	@Test
	void rejectsAnOversizedResponseUnread() {
		respond(200, OK_CHAT + " ".repeat(5000));
		assertThatThrownBy(() -> chat("max_completion_tokens", ProviderBudgetGuard.UNLIMITED, 1, 5, 1024)
				.complete("s", "u")).hasMessageContaining("size limit");
	}

	@Test
	void neverPutsTheKeyOrProviderTextInTheFailureMessage() {
		respond(500, "{\"error\":{\"message\":\"sk-test-not-a-real-key leaked\"}}");
		respond(500, "{\"error\":{\"message\":\"sk-test-not-a-real-key leaked\"}}");
		assertThatThrownBy(() -> chat().complete("s", "u"))
				.satisfies(e -> assertThat(e.getMessage()).doesNotContain("sk-test", "leaked"));
	}

	@Test
	void rejectsInvalidEmbeddingVectors() {
		String[] invalid = {
				"{\"data\":[{\"index\":0,\"embedding\":[0,0,0]},{\"index\":1,\"embedding\":[1,0,0]}]}",
				"{\"data\":[{\"index\":0,\"embedding\":[1e400,0,0]},{\"index\":1,\"embedding\":[1,0,0]}]}",
				"{\"data\":[{\"index\":0,\"embedding\":[\"1\",0,0]},{\"index\":1,\"embedding\":[1,0,0]}]}",
				"{\"data\":[{\"index\":0,\"embedding\":[1,0]},{\"index\":1,\"embedding\":[1,0,0]}]}",
				"{\"data\":[{\"index\":0,\"embedding\":[1,0,0]}]}",
				"{\"data\":[]}" };
		for (String body : invalid) {
			respond(200, body);
			assertThatThrownBy(() -> embeddings(0, ProviderBudgetGuard.UNLIMITED).embed(List.of("a", "b")))
					.as(body).isInstanceOf(EmbeddingException.class);
		}
	}

	@Test
	void checksTheConfiguredDimensionAndInputLimit() {
		respond(200, "{\"data\":[{\"index\":0,\"embedding\":[1,0,0]},{\"index\":1,\"embedding\":[0,1,0]}]}");
		assertThatThrownBy(() -> embeddings(1536, ProviderBudgetGuard.UNLIMITED).embed(List.of("a", "b")))
				.hasMessageContaining("dimension");

		requestBodies.clear();
		assertThatThrownBy(() -> embeddings(0, ProviderBudgetGuard.UNLIMITED).embed(List.of("x".repeat(4001), "b")))
				.hasMessageContaining("input exceeds");
		assertThatThrownBy(() -> embeddings(0, ProviderBudgetGuard.UNLIMITED).embed(List.of(" ", "b")))
				.hasMessageContaining("empty");
		assertThat(requestBodies).isEmpty();
	}

	@Test
	void settlesEmbeddingUsageAndChecksTheModelWhenEnforcing() {
		LedgerBudgetGuard guard = ledger(30, 130);
		respond(200, "{\"model\":\"embed-model\",\"usage\":{\"prompt_tokens\":7},"
				+ "\"data\":[{\"index\":1,\"embedding\":[0,1]},{\"index\":0,\"embedding\":[1,0]}]}");
		List<float[]> vectors = embeddings(0, guard).embed(List.of("resume", "job"));
		assertThat(vectors.get(0)).containsExactly(1f, 0f);
		assertThat(guard.totals().embeddingInputTokens()).isEqualTo(7);

		respond(200, "{\"usage\":{\"prompt_tokens\":7},\"data\":[{\"index\":0,\"embedding\":[1,0]},"
				+ "{\"index\":1,\"embedding\":[0,1]}]}");
		assertThatThrownBy(() -> embeddings(0, guard).embed(List.of("resume", "job")))
				.hasMessageContaining("unexpected model");
	}

}
