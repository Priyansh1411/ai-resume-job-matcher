package com.resumematcher.backend.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.util.concurrent.atomic.AtomicInteger;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import com.resumematcher.backend.testsupport.SyntheticDocuments;
import com.resumematcher.backend.testsupport.TestAuthSupport;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.transaction.annotation.Transactional;

/**
 * The whole application with the real provider clients and a malformed dummy
 * key (a newline inside it - the JDK's own header check would quote the
 * value). Over HTTP the user sees only the usual fallback or generic error,
 * the log never contains the key, and nothing reaches the provider.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
@Transactional
class ProviderCredentialLeakIntegrationTest extends AbstractMySqlIntegrationTest {

	private static final String MARKER = "DUMMYKEYMARKER";
	private static final AtomicInteger PROVIDER_REQUESTS = new AtomicInteger();
	private static final HttpServer PROVIDER = startProvider();

	private static final String JOB = "We are looking for a backend engineer experienced with Java, "
			+ "Kubernetes and AWS to help build and operate our cloud platform at scale.";

	@Autowired
	private MockMvc mockMvc;

	private final ObjectMapper objectMapper = new ObjectMapper();
	private String authHeader;

	private static HttpServer startProvider() {
		try {
			HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
			server.createContext("/", exchange -> {
				PROVIDER_REQUESTS.incrementAndGet();
				byte[] bytes = "{}".getBytes();
				exchange.sendResponseHeaders(500, bytes.length);
				try (OutputStream out = exchange.getResponseBody()) {
					out.write(bytes);
				}
			});
			server.start();
			return server;
		} catch (IOException e) {
			throw new IllegalStateException(e);
		}
	}

	@AfterAll
	static void stopProvider() {
		PROVIDER.stop(0);
	}

	@DynamicPropertySource
	static void providerProperties(DynamicPropertyRegistry registry) {
		String url = "http://127.0.0.1:" + PROVIDER.getAddress().getPort() + "/v1";
		registry.add("analysis.enabled", () -> "true");
		registry.add("matching.semantic.enabled", () -> "true");
		registry.add("chat.api.base-url", () -> url);
		registry.add("embedding.api.base-url", () -> url);
		registry.add("chat.api.key", () -> "sk-" + MARKER + "\ninjected-header: value");
		registry.add("embedding.api.key", () -> "sk-" + MARKER + "\r\nsecond");
	}

	@BeforeEach
	void authenticate() throws Exception {
		authHeader = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
	}

	@Test
	void analysisWithAMalformedKeyIsAGeneric503AndTheKeyIsNeverLogged(CapturedOutput output) throws Exception {
		String resumeId = upload();

		MvcResult result = mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/" + resumeId + "/analysis")
						.header("Authorization", authHeader)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + JOB + "\",\"externalAiConsent\":true}"))
				.andExpect(MockMvcResultMatchers.status().isServiceUnavailable())
				.andReturn();

		assertThat(objectMapper.readTree(result.getResponse().getContentAsString()).get("error").asText())
				.isEqualTo("AI analysis is temporarily unavailable. Please try again later.");
		assertThat(result.getResponse().getContentAsString()).doesNotContain(MARKER, "Exception", "at com.");
		assertThat(output.getAll()).doesNotContain(MARKER).contains("Chat completion API key is malformed");
		assertThat(PROVIDER_REQUESTS).hasValue(0);
	}

	@Test
	void semanticMatchingWithAMalformedKeyFallsBackAndTheKeyIsNeverLogged(CapturedOutput output) throws Exception {
		String resumeId = upload();

		MvcResult result = mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/" + resumeId + "/match")
						.header("Authorization", authHeader)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + JOB + "\",\"useExternalAi\":true}"))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andReturn();

		JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
		assertThat(json.get("matchingMode").asText()).isEqualTo("KEYWORD_FALLBACK");
		assertThat(json.get("matchScorePercentage").asInt()).isEqualTo(33);
		assertThat(result.getResponse().getContentAsString()).doesNotContain(MARKER);
		assertThat(output.getAll()).doesNotContain(MARKER).contains("Embedding API key is malformed");
		assertThat(PROVIDER_REQUESTS).hasValue(0);
	}

	@Test
	void prometheusMetricsNeverCarryTheKey() throws Exception {
		String resumeId = upload();
		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/" + resumeId + "/match")
				.header("Authorization", authHeader)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"jobDescription\":\"" + JOB + "\",\"useExternalAi\":true}"));

		String metrics = mockMvc.perform(MockMvcRequestBuilders.get("/actuator/prometheus")
						.header("Authorization", authHeader))
				.andReturn().getResponse().getContentAsString();

		assertThat(metrics).doesNotContain(MARKER);
	}

	private String upload() throws Exception {
		byte[] content = SyntheticDocuments.createSamplePdf("Skilled in Java, Docker and MySQL.");
		MockMultipartFile file = new MockMultipartFile("file", "resume.pdf", "application/pdf", content);
		String body = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file)
						.header("Authorization", authHeader))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andReturn().getResponse().getContentAsString();
		return objectMapper.readTree(body).get("id").asText();
	}

}
