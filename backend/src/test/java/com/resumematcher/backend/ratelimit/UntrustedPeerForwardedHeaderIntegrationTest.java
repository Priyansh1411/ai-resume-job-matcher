package com.resumematcher.backend.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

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
 * The other half of {@link TrustedProxyClientIpRateLimitIntegrationTest}:
 * the application's own default configuration (TRUSTED_PROXIES unset - e.g.
 * running the jar directly for local development) must trust no proxy at
 * all, so a client connecting straight to the backend can't choose its rate
 * limit bucket by sending X-Forwarded-For. Spring Boot's built-in default
 * would trust every private range, including this test's 127.0.0.1.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "rate-limit.enabled=true")
@Import(RequestInfoEchoConfiguration.class)
class UntrustedPeerForwardedHeaderIntegrationTest extends AbstractMySqlIntegrationTest {

	@LocalServerPort
	private int port;

	private RealHttpTestClient client;

	@BeforeEach
	void setUp() {
		client = new RealHttpTestClient(port);
	}

	@Test
	void forwardingHeadersFromAnUntrustedPeerAreIgnored() {
		Response response = client.get(RequestInfoEchoConfiguration.PATH,
				"X-Forwarded-For", "198.51.100.7",
				"X-Forwarded-Proto", "https",
				"X-Forwarded-Host", "attacker.example");

		assertThat(response.json().get("remoteAddr").asText()).isEqualTo("127.0.0.1");
		assertThat(response.json().get("secure").asBoolean()).isFalse();
		assertThat(response.json().get("serverName").asText()).isEqualTo("127.0.0.1");
	}

	@Test
	void spoofedForwardedAddressesCannotBypassTheRegistrationLimit() {
		for (int i = 0; i < 3; i++) {
			assertThat(client.register(RealHttpTestClient.uniqueEmail("spoof"), "correct-horse-battery-staple",
					"X-Forwarded-For", "203.0.113." + i).status()).isEqualTo(201);
		}

		Response rejected = client.register(RealHttpTestClient.uniqueEmail("spoof"), "correct-horse-battery-staple",
				"X-Forwarded-For", "203.0.113.250");

		assertThat(rejected.status()).isEqualTo(429);
		assertThat(rejected.json().get("error").asText()).isEqualTo("Too many requests. Please try again later.");
		assertThat(rejected.header("Retry-After")).isNotBlank();
	}

}
