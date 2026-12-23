package com.resumematcher.backend.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import com.resumematcher.backend.testsupport.RealHttpTestClient;
import com.resumematcher.backend.testsupport.RealHttpTestClient.Response;
import com.resumematcher.backend.testsupport.RequestInfoEchoConfiguration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/**
 * Regression tests for the Batch 2 finding that the per-IP auth rate limits
 * were one global budget behind nginx (every request arrived from nginx's
 * address). Runs a real embedded Tomcat, so the real RemoteIpValve configured
 * in application.properties is what resolves the client address - with this
 * test's own HTTP client (connecting from 127.0.0.1) playing the role of the
 * trusted nginx proxy via TRUSTED_PROXIES, exactly as compose.yaml configures
 * the real nginx container's address.
 *
 * <p>Uses the real default limits (3 registrations and 5 logins per minute
 * per IP, 5 logins per minute per account, 60 general and 10 AI-tier
 * requests per minute per user): only {@code rate-limit.enabled} is turned
 * back on, nothing else is overridden. Each test uses its own client
 * addresses and accounts, since buckets are shared across the whole context.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"rate-limit.enabled=true",
		"TRUSTED_PROXIES=127.0.0.1/32"
})
@Import(RequestInfoEchoConfiguration.class)
class TrustedProxyClientIpRateLimitIntegrationTest extends AbstractMySqlIntegrationTest {

	private static final String PASSWORD = "correct-horse-battery-staple";
	private static final String TOO_MANY_REQUESTS = "Too many requests. Please try again later.";

	@LocalServerPort
	private int port;

	private RealHttpTestClient client;

	@BeforeEach
	void setUp() {
		client = new RealHttpTestClient(port);
	}

	@Test
	void theClientAddressReportedByTheTrustedProxyBecomesTheRemoteAddress() {
		Response response = client.get(RequestInfoEchoConfiguration.PATH,
				"X-Forwarded-For", "198.51.100.7",
				"X-Forwarded-Proto", "https",
				"X-Forwarded-Host", "attacker.example",
				"X-Forwarded-Port", "4444");

		assertThat(response.status()).isEqualTo(200);
		assertThat(response.json().get("remoteAddr").asText()).isEqualTo("198.51.100.7");
		// The protocol header from the trusted proxy is honoured...
		assertThat(response.json().get("secure").asBoolean()).isTrue();
		// ...but host and port forwarding are deliberately disabled.
		assertThat(response.json().get("serverName").asText()).isEqualTo("127.0.0.1");
		assertThat(response.json().get("serverPort").asInt()).isNotEqualTo(4444);
	}

	@Test
	void twoClientsBehindTheProxyHaveIndependentRegistrationBudgets() {
		String clientA = "198.51.100.10";
		String clientB = "198.51.100.11";

		for (int i = 0; i < 3; i++) {
			assertThat(client.register(RealHttpTestClient.uniqueEmail("reg-a"), PASSWORD,
					"X-Forwarded-For", clientA).status()).isEqualTo(201);
		}
		Response rejected = client.register(RealHttpTestClient.uniqueEmail("reg-a"), PASSWORD,
				"X-Forwarded-For", clientA);
		assertTooManyRequests(rejected);

		// Client A exhausting its budget must not block client B.
		assertThat(client.register(RealHttpTestClient.uniqueEmail("reg-b"), PASSWORD,
				"X-Forwarded-For", clientB).status()).isEqualTo(201);
	}

	@Test
	void twoClientsBehindTheProxyHaveIndependentLoginBudgets() {
		String clientA = "198.51.100.20";
		String clientB = "198.51.100.21";
		String accountOfB = RealHttpTestClient.uniqueEmail("login-b");
		assertThat(client.register(accountOfB, PASSWORD, "X-Forwarded-For", clientB).status()).isEqualTo(201);

		// Five failed logins against five different (unknown) accounts: only the
		// per-IP budget is exhausted, never a per-account one.
		for (int i = 0; i < 5; i++) {
			assertThat(client.login(RealHttpTestClient.uniqueEmail("nobody"), "wrong-password",
					"X-Forwarded-For", clientA).status()).isEqualTo(401);
		}
		assertTooManyRequests(client.login(RealHttpTestClient.uniqueEmail("nobody"), "wrong-password",
				"X-Forwarded-For", clientA));

		Response loginB = client.login(accountOfB, PASSWORD, "X-Forwarded-For", clientB);
		assertThat(loginB.status()).isEqualTo(200);
		assertThat(loginB.json().get("token").asText()).isNotBlank();
	}

	@Test
	void aClientCannotEscapeItsBudgetByPrependingAddressesToTheForwardedChain() {
		// nginx overwrites X-Forwarded-For, so this chain could only reach the
		// backend from a misconfigured proxy - and even then RemoteIpValve reads
		// it right to left and stops at the first untrusted address, which is the
		// one the proxy itself appended. The client-controlled prefix is ignored.
		String realClient = "198.51.100.30";
		for (int i = 0; i < 3; i++) {
			assertThat(client.register(RealHttpTestClient.uniqueEmail("chain"), PASSWORD,
					"X-Forwarded-For", "203.0.113." + i + ", " + realClient).status()).isEqualTo(201);
		}
		assertTooManyRequests(client.register(RealHttpTestClient.uniqueEmail("chain"), PASSWORD,
				"X-Forwarded-For", "203.0.113.99, " + realClient));
	}

	@Test
	void thePerAccountLoginLimitStillAppliesAcrossDifferentClientAddresses() {
		String account = RealHttpTestClient.uniqueEmail("per-account");
		assertThat(client.register(account, PASSWORD, "X-Forwarded-For", "198.51.100.40").status()).isEqualTo(201);

		// Five failures against one account, each from a different address, so no
		// per-IP budget is ever exhausted...
		for (int i = 0; i < 5; i++) {
			assertThat(client.login(account, "wrong-password",
					"X-Forwarded-For", "198.51.100." + (41 + i)).status()).isEqualTo(401);
		}
		// ...yet the account itself is now throttled, even from a fresh address
		// and with the correct password.
		assertTooManyRequests(client.login(account, PASSWORD, "X-Forwarded-For", "198.51.100.49"));
	}

	@Test
	void perUserLimitsCannotBeBypassedByChangingTheForwardedAddress() {
		String token = client.register(RealHttpTestClient.uniqueEmail("per-user"), PASSWORD,
				"X-Forwarded-For", "198.51.100.50").json().get("token").asText();
		String unknownResume = "/api/resumes/" + UUID.randomUUID() + "/profile";

		// The general /api/resumes/** limit is keyed by user id, so 60 requests
		// spread over 60 different forwarded addresses still share one budget.
		for (int i = 0; i < 60; i++) {
			assertThat(client.get(unknownResume, "Authorization", "Bearer " + token,
					"X-Forwarded-For", "203.0.113." + i).status()).isEqualTo(404);
		}
		assertTooManyRequests(client.get(unknownResume, "Authorization", "Bearer " + token,
				"X-Forwarded-For", "203.0.113.200"));
	}

	@Test
	void theAiTierLimitCannotBeBypassedByChangingTheForwardedAddress() {
		String token = client.register(RealHttpTestClient.uniqueEmail("ai-tier"), PASSWORD,
				"X-Forwarded-For", "198.51.100.60").json().get("token").asText();
		String match = "/api/resumes/" + UUID.randomUUID() + "/match";
		String body = "{\"jobDescription\":\"" + "Java and Spring Boot developer needed. ".repeat(5) + "\"}";

		for (int i = 0; i < 10; i++) {
			assertThat(client.postJson(match, body, "Authorization", "Bearer " + token,
					"X-Forwarded-For", "203.0.113." + i).status()).isEqualTo(404);
		}
		assertTooManyRequests(client.postJson(match, body, "Authorization", "Bearer " + token,
				"X-Forwarded-For", "203.0.113.201"));
	}

	private static void assertTooManyRequests(Response response) {
		assertThat(response.status()).isEqualTo(429);
		assertThat(response.header("Content-Type")).startsWith("application/json");
		assertThat(response.json().get("error").asText()).isEqualTo(TOO_MANY_REQUESTS);
		assertThat(Long.parseLong(response.header("Retry-After"))).isPositive();
	}

}
