package com.resumematcher.backend.testsupport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

/**
 * Sends real HTTP requests over a real socket to an embedded server started
 * with {@code RANDOM_PORT}. MockMvc can't be used for anything involving the
 * client address: it never goes through Tomcat's connector or valves (so
 * RemoteIpValve never runs) and fakes {@code getRemoteAddr()} instead.
 *
 * <p>Always connects to {@code 127.0.0.1} explicitly (never "localhost",
 * which may resolve to {@code ::1}), so the server-side TCP peer is a known,
 * fixed address the test can configure as trusted or untrusted.
 */
public final class RealHttpTestClient {

	private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

	private final HttpClient httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
	private final String baseUrl;

	public RealHttpTestClient(int port) {
		this.baseUrl = "http://127.0.0.1:" + port;
	}

	public Response postJson(String path, String json, String... headerNameValuePairs) {
		HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
				.timeout(Duration.ofSeconds(30))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(json));
		return send(withHeaders(builder, headerNameValuePairs));
	}

	public Response get(String path, String... headerNameValuePairs) {
		HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(baseUrl + path))
				.timeout(Duration.ofSeconds(30))
				.GET();
		return send(withHeaders(builder, headerNameValuePairs));
	}

	public Response register(String email, String password, String... headerNameValuePairs) {
		return postJson("/api/auth/register", credentialsJson(email, password), headerNameValuePairs);
	}

	public Response login(String email, String password, String... headerNameValuePairs) {
		return postJson("/api/auth/login", credentialsJson(email, password), headerNameValuePairs);
	}

	public static String uniqueEmail(String prefix) {
		return prefix + "-" + UUID.randomUUID() + "@example.test";
	}

	private static String credentialsJson(String email, String password) {
		return "{\"email\":\"" + email + "\",\"password\":\"" + password + "\"}";
	}

	private static HttpRequest withHeaders(HttpRequest.Builder builder, String... headerNameValuePairs) {
		if (headerNameValuePairs.length % 2 != 0) {
			throw new IllegalArgumentException("Headers must be given as name/value pairs");
		}
		for (int i = 0; i < headerNameValuePairs.length; i += 2) {
			builder.header(headerNameValuePairs[i], headerNameValuePairs[i + 1]);
		}
		return builder.build();
	}

	private Response send(HttpRequest request) {
		try {
			HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
			return new Response(response);
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new IllegalStateException(e);
		}
	}

	public record Response(HttpResponse<String> raw) {

		public int status() {
			return raw.statusCode();
		}

		public String body() {
			return raw.body();
		}

		public String header(String name) {
			return raw.headers().firstValue(name).orElse(null);
		}

		public JsonNode json() {
			try {
				return OBJECT_MAPPER.readTree(raw.body());
			} catch (IOException e) {
				throw new UncheckedIOException(e);
			}
		}

	}

}
