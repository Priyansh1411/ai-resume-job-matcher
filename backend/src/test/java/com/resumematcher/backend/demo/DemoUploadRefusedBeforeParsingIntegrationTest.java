package com.resumematcher.backend.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;

/**
 * On a real server (not MockMvc, whose multipart requests arrive already
 * parsed): in the public demo an upload is refused before its body is read.
 * The body here is not valid multipart, so any attempt to parse it would fail
 * with a different status; the demo's 403 shows it was never parsed, and so
 * never written to the servlet container's temporary directory either.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = "public-demo.enabled=true")
@DirtiesContext
class DemoUploadRefusedBeforeParsingIntegrationTest extends AbstractMySqlIntegrationTest {

	private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

	@LocalServerPort
	private int port;

	private final HttpClient http = HttpClient.newHttpClient();

	@Test
	void anUploadIsRefusedWithoutParsingItsBody() throws Exception {
		String token = register();

		HttpResponse<String> response = http.send(malformedUpload(token), HttpResponse.BodyHandlers.ofString());

		assertThat(response.statusCode()).isEqualTo(403);
		assertThat(OBJECT_MAPPER.readTree(response.body()).get("error").asText())
				.isEqualTo(DemoInputPolicy.UPLOADS_DISABLED);
	}

	private HttpRequest malformedUpload(String token) {
		return HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/resumes/upload"))
				.header("Authorization", "Bearer " + token)
				.header("Content-Type", "multipart/form-data; boundary=never-appears")
				.POST(HttpRequest.BodyPublishers.ofString("this is not a multipart body at all"))
				.build();
	}

	private String register() throws Exception {
		String body = OBJECT_MAPPER.writeValueAsString(java.util.Map.of(
				"email", "parse-" + UUID.randomUUID() + "@example.test", "password", "correct-horse-battery-staple"));
		HttpResponse<String> response = http.send(HttpRequest.newBuilder(
						URI.create("http://localhost:" + port + "/api/auth/register"))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
		assertThat(response.statusCode()).isEqualTo(201);
		return OBJECT_MAPPER.readTree(response.body()).get("token").asText();
	}

}
