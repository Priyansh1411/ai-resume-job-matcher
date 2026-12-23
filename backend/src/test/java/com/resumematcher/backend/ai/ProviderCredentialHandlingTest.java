package com.resumematcher.backend.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;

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
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;

/**
 * Malformed, missing and rejected credentials, with dummy keys only. Every
 * dummy key carries the marker {@link #MARKER}; it must never appear in an
 * exception message (anywhere in the cause chain), in the log, or on the
 * wire as anything but a well-formed bearer token - and a key that can't be
 * sent safely is not sent at all, so nothing reaches the provider and no
 * budget is reserved.
 */
@ExtendWith(OutputCaptureExtension.class)
class ProviderCredentialHandlingTest {

	private static final String MARKER = "DUMMYKEYMARKER";

	private HttpServer server;
	private String baseUrl;
	private final AtomicInteger requests = new AtomicInteger();
	private final List<String> authorizationHeaders = new CopyOnWriteArrayList<>();
	private volatile int status = 200;
	private volatile String body = "{}";
	private volatile long delayMillis;
	private final OpenAiMetrics metrics = new OpenAiMetrics(new SimpleMeterRegistry());

	@BeforeEach
	void start() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/", exchange -> {
			requests.incrementAndGet();
			authorizationHeaders.add(String.valueOf(exchange.getRequestHeaders().getFirst("Authorization")));
			exchange.getRequestBody().readAllBytes();
			if (delayMillis > 0) {
				try {
					Thread.sleep(delayMillis);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				}
			}
			byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
			exchange.sendResponseHeaders(status, bytes.length);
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

	/** Keys the JDK refuses as a header value (its exception quotes the value) or that are not one token. */
	static Stream<String> malformedKeys() {
		return Stream.of(
				"sk-" + MARKER + "\nsecond-line",
				"sk-" + MARKER + "\rcarriage-return",
				"sk-" + MARKER + "\u0000nul",
				"sk-" + MARKER + "\u2028line-separator",
				"sk-" + MARKER + " inner-space",
				"sk-" + MARKER + "\tinner-tab",
				"sk-" + MARKER + "\u00e9non-ascii",
				"\"sk-" + MARKER + "\"\u007f");
	}

	@ParameterizedTest
	@MethodSource("malformedKeys")
	void aMalformedChatKeyIsRefusedUnsentAndNeverQuoted(String key, CapturedOutput output) {
		RecordingGuard guard = new RecordingGuard();
		OpenAiChatClient client = chat(key, guard, 5);

		Throwable thrown = catchThrowable(() -> client.complete("system", "user"));

		assertThat(thrown).isInstanceOf(AnalysisUnavailableException.class)
				.hasMessage("Chat completion API key is malformed: it must be a single token of printable ASCII characters");
		assertNoMarker(thrown, output);
		assertThat(requests).hasValue(0);
		assertThat(guard.reservations).hasValue(0);
	}

	@ParameterizedTest
	@MethodSource("malformedKeys")
	void aMalformedEmbeddingKeyIsRefusedUnsentAndNeverQuoted(String key, CapturedOutput output) {
		RecordingGuard guard = new RecordingGuard();
		OpenAiCompatibleEmbeddingClient client = embeddings(key, guard);

		Throwable thrown = catchThrowable(() -> client.embed("Backend developer with Java."));

		assertThat(thrown).isInstanceOf(EmbeddingException.class)
				.hasMessage("Embedding API key is malformed: it must be a single token of printable ASCII characters");
		assertNoMarker(thrown, output);
		assertThat(requests).hasValue(0);
		assertThat(guard.reservations).hasValue(0);
	}

	@Test
	void aMalformedKeyIsReportedOnceAtStartupWithoutItsValue(CapturedOutput output) {
		chat("sk-" + MARKER + "\nx", new RecordingGuard(), 5);
		embeddings("sk-" + MARKER + "\nx", new RecordingGuard());

		assertThat(output.getAll()).contains("chat.api.key is malformed", "embedding.api.key is malformed");
		assertThat(output.getAll()).doesNotContain(MARKER);
	}

	@Test
	void aMissingKeyIsRefusedUnsent(CapturedOutput output) {
		for (String key : new String[] {null, "", "   ", "\n"}) {
			Throwable chat = catchThrowable(() -> chat(key, new RecordingGuard(), 5).complete("s", "u"));
			Throwable embedding = catchThrowable(() -> embeddings(key, new RecordingGuard()).embed("text"));
			assertThat(chat).hasMessage("Chat completion API key is not configured");
			assertThat(embedding).hasMessage("Embedding API key is not configured");
		}
		assertThat(requests).hasValue(0);
	}

	@Test
	void surroundingWhitespaceIsTrimmedAndTheTokenSentAsIs() {
		body = "{\"model\":\"chat-model\",\"choices\":[{\"finish_reason\":\"stop\",\"message\":{\"content\":\"{}\"}}],"
				+ "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1}}";
		chat("  sk-dummy-well-formed \n", ProviderBudgetGuard.UNLIMITED, 5).complete("s", "u");

		assertThat(authorizationHeaders).containsExactly("Bearer sk-dummy-well-formed");
	}

	@Test
	void anAuthenticationErrorThatEchoesTheKeyReportsOnlyTheStatus(CapturedOutput output) {
		status = 401;
		body = "{\"error\":{\"message\":\"Incorrect API key provided: sk-" + MARKER + "-abcd. You can find your API "
				+ "key at https://example.invalid/keys.\",\"type\":\"invalid_request_error\",\"code\":\"invalid_api_key\"}}";
		String key = "sk-" + MARKER + "-abcd";

		Throwable chat = catchThrowable(() -> chat(key, ProviderBudgetGuard.UNLIMITED, 5).complete("s", "u"));
		Throwable embedding = catchThrowable(() -> embeddings(key, ProviderBudgetGuard.UNLIMITED).embed("text"));

		assertThat(chat).isInstanceOf(AnalysisUnavailableException.class)
				.hasMessage("Chat completion API returned status 401");
		assertThat(embedding).isInstanceOf(EmbeddingException.class).hasMessage("Embedding API returned status 401");
		assertNoMarker(chat, output);
		assertNoMarker(embedding, output);
	}

	@Test
	void anUnexpectedBodyThatContainsTheKeyIsNeverCarriedInTheCauseChain(CapturedOutput output) {
		String key = "sk-" + MARKER + "-abcd";
		// The last two are single tokens a JSON parser quotes in its own error message.
		for (String unexpected : List.of("<html>Bearer sk-" + MARKER + "-abcd</html>",
				"{\"choices\": [ sk-" + MARKER + "-abcd ]", "sk-" + MARKER + "-abcd", "sk" + MARKER + "abcd",
				"{\"model\":\"chat-model\",\"choices\":[ sk" + MARKER + " ]}")) {
			body = unexpected;
			Throwable chat = catchThrowable(() -> chat(key, ProviderBudgetGuard.UNLIMITED, 5).complete("s", "u"));
			Throwable embedding = catchThrowable(() -> embeddings(key, ProviderBudgetGuard.UNLIMITED).embed("text"));
			assertThat(chat).isInstanceOf(AnalysisUnavailableException.class);
			assertThat(embedding).isInstanceOf(EmbeddingException.class);
			assertNoMarker(chat, output);
			assertNoMarker(embedding, output);
		}
	}

	@Test
	void timeoutsAndNetworkErrorsNeverQuoteTheKey(CapturedOutput output) throws IOException {
		String key = "sk-" + MARKER + "-abcd";
		delayMillis = 2500;
		Throwable timeout = catchThrowable(() -> chat(key, ProviderBudgetGuard.UNLIMITED, 1).complete("s", "u"));
		assertThat(timeout).isInstanceOf(AnalysisUnavailableException.class).hasMessage("Provider request timed out");
		assertNoMarker(timeout, output);

		int closedPort;
		try (ServerSocket socket = new ServerSocket(0)) {
			closedPort = socket.getLocalPort();
		}
		OpenAiChatClient unreachable = new OpenAiChatClient("http://127.0.0.1:" + closedPort + "/v1", key,
				"chat-model", "max_completion_tokens", 1000, 8000, 5, 65536, 1, ProviderBudgetGuard.UNLIMITED, metrics);
		Throwable network = catchThrowable(() -> unreachable.complete("s", "u"));
		assertThat(network).isInstanceOf(AnalysisUnavailableException.class)
				.hasMessage("Could not connect to the provider");
		assertNoMarker(network, output);
	}

	@Test
	void aMalformedBaseUrlIsRefusedWithAFixedMessage(CapturedOutput output) {
		OpenAiChatClient client = new OpenAiChatClient("http://exa mple.invalid/v1?key=" + MARKER, "sk-dummy",
				"chat-model", "max_completion_tokens", 1000, 8000, 5, 65536, 1, ProviderBudgetGuard.UNLIMITED, metrics);

		Throwable thrown = catchThrowable(() -> client.complete("s", "u"));

		assertThat(thrown).isInstanceOf(AnalysisUnavailableException.class)
				.hasMessage("Chat completion API base URL is not a valid URL");
		assertNoMarker(thrown, output);
	}

	@Test
	void aRequestThatCannotBeBuiltIsRefusedBeforeAnyBudgetIsReserved() {
		RecordingGuard guard = new RecordingGuard();
		ProviderRequestExecutor executor = new ProviderRequestExecutor(java.time.Duration.ofSeconds(1), guard);

		Throwable thrown = catchThrowable(() -> executor.post(
				new ProviderBudgetGuard.Call(ProviderBudgetGuard.Kind.CHAT, "chat-model", baseUrl, 10, 10),
				java.net.URI.create(baseUrl + "/chat/completions"), "sk-" + MARKER + "\nx", "{}",
				new ProviderRequestExecutor.Settings(1, java.time.Duration.ofSeconds(1), 1024,
						java.time.Duration.ZERO)));

		assertThat(thrown).isInstanceOf(ProviderRequestExecutor.ProviderCallException.class)
				.hasMessage("Provider request could not be built from the configured key and base URL")
				.hasNoCause();
		assertThat(guard.reservations).hasValue(0);
		assertThat(requests).hasValue(0);
	}

	private static void assertNoMarker(Throwable thrown, CapturedOutput output) {
		for (Throwable t = thrown; t != null; t = t.getCause()) {
			assertThat(String.valueOf(t.getMessage())).doesNotContain(MARKER);
			assertThat(t.toString()).doesNotContain(MARKER);
			for (Throwable suppressed : t.getSuppressed()) {
				assertThat(suppressed.toString()).doesNotContain(MARKER);
			}
		}
		assertThat(output.getAll()).doesNotContain(MARKER);
	}

	private OpenAiChatClient chat(String key, ProviderBudgetGuard guard, int timeoutSeconds) {
		return new OpenAiChatClient(baseUrl, key, "chat-model", "max_completion_tokens", 1000, 8000, timeoutSeconds,
				65536, 1, guard, metrics);
	}

	private OpenAiCompatibleEmbeddingClient embeddings(String key, ProviderBudgetGuard guard) {
		return new OpenAiCompatibleEmbeddingClient(baseUrl, key, "embed-model", 4000, 0, 5, 4_194_304, 1, guard,
				metrics);
	}

	/** Lets every call through and counts reservations. */
	private static final class RecordingGuard implements ProviderBudgetGuard {

		final AtomicInteger reservations = new AtomicInteger();

		@Override
		public Reservation reserve(Call call) {
			reservations.incrementAndGet();
			return UNLIMITED.reserve(call);
		}

		@Override
		public boolean enforcing() {
			return false;
		}
	}

}
