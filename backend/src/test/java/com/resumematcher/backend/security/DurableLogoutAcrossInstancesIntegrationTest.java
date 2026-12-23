package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

import com.resumematcher.backend.ResumeMatcherBackendApplication;
import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import com.resumematcher.backend.testsupport.RealHttpTestClient;
import org.junit.jupiter.api.Test;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;

/**
 * Regression test for Batch 2 finding S2 - a logged-out token became valid
 * again after a backend restart, because revocations only lived in memory.
 * Starts real application instances (real Tomcat, real filter chain) against
 * the shared MySQL test container, the way separate backend processes would:
 * one after another to model a restart, and side by side to model two
 * instances behind a load balancer sharing one database.
 */
class DurableLogoutAcrossInstancesIntegrationTest extends AbstractMySqlIntegrationTest {

	private static final String PASSWORD = "correct-horse-battery-staple";
	private static final String PROTECTED_PATH = "/api/resumes/" + UUID.randomUUID() + "/profile";

	@Test
	void aLoggedOutTokenStaysRejectedAfterTheBackendRestarts() {
		String revokedToken;
		String otherUsersToken;
		try (ConfigurableApplicationContext first = startInstance()) {
			RealHttpTestClient client = clientFor(first);
			revokedToken = registerAndGetToken(client);
			otherUsersToken = registerAndGetToken(client);

			assertThat(client.get(PROTECTED_PATH, bearer(revokedToken)).status()).isEqualTo(404);
			assertThat(client.postJson("/api/auth/logout", "", bearer(revokedToken)).status()).isEqualTo(204);
			assertThat(client.get(PROTECTED_PATH, bearer(revokedToken)).status()).isEqualTo(401);
		}

		try (ConfigurableApplicationContext restarted = startInstance()) {
			RealHttpTestClient client = clientFor(restarted);

			// Before the fix this was 404 (authenticated again: the revocation was gone).
			assertThat(client.get(PROTECTED_PATH, bearer(revokedToken)).status()).isEqualTo(401);
			// An unrelated user's token issued before the restart is unaffected.
			assertThat(client.get(PROTECTED_PATH, bearer(otherUsersToken)).status()).isEqualTo(404);
		}
	}

	@Test
	void aLogoutOnOneInstanceIsHonouredImmediatelyByAnotherSharingTheDatabase() {
		try (ConfigurableApplicationContext instanceA = startInstance();
				ConfigurableApplicationContext instanceB = startInstance()) {
			RealHttpTestClient clientA = clientFor(instanceA);
			RealHttpTestClient clientB = clientFor(instanceB);
			String token = registerAndGetToken(clientA);

			assertThat(clientB.get(PROTECTED_PATH, bearer(token)).status()).isEqualTo(404);
			assertThat(clientA.postJson("/api/auth/logout", "", bearer(token)).status()).isEqualTo(204);

			assertThat(clientB.get(PROTECTED_PATH, bearer(token)).status()).isEqualTo(401);
		}
	}

	// Passed as command-line arguments: SpringApplicationBuilder.properties()
	// would only set defaults, which application.properties' own
	// ${MYSQL_USER}-style datasource settings take precedence over.
	private static ConfigurableApplicationContext startInstance() {
		Map<String, Object> properties = new HashMap<>(datasourceProperties());
		properties.put("server.port", "0");
		String[] args = properties.entrySet().stream()
				.map(entry -> "--" + entry.getKey() + "=" + entry.getValue())
				.toArray(String[]::new);
		return new SpringApplicationBuilder(ResumeMatcherBackendApplication.class).run(args);
	}

	private static RealHttpTestClient clientFor(ConfigurableApplicationContext context) {
		return new RealHttpTestClient(Integer.parseInt(context.getEnvironment().getProperty("local.server.port")));
	}

	private static String registerAndGetToken(RealHttpTestClient client) {
		var response = client.register(RealHttpTestClient.uniqueEmail("durable-logout"), PASSWORD);
		assertThat(response.status()).isEqualTo(201);
		return response.json().get("token").asText();
	}

	private static String[] bearer(String token) {
		return new String[] {"Authorization", "Bearer " + token};
	}

}
