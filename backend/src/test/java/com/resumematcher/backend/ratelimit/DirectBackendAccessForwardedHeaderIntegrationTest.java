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
 * The production trust boundary: compose.yaml trusts exactly the nginx
 * container's fixed address (10.213.84.10/32). Any other peer reaching the
 * backend directly - another container on the network, or the Docker host via
 * the bridge gateway - is played here by this test's own 127.0.0.1 client,
 * which is a private address but not the trusted one, so its forwarding
 * headers must be ignored and its requests limited by its own address.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
		"rate-limit.enabled=true",
		"TRUSTED_PROXIES=10.213.84.10/32"
})
@Import(RequestInfoEchoConfiguration.class)
class DirectBackendAccessForwardedHeaderIntegrationTest extends AbstractMySqlIntegrationTest {

	@LocalServerPort
	private int port;

	private RealHttpTestClient client;

	@BeforeEach
	void setUp() {
		client = new RealHttpTestClient(port);
	}

	@Test
	void aPeerOtherThanTheTrustedProxyCannotSpoofItsAddress() {
		Response response = client.get(RequestInfoEchoConfiguration.PATH, "X-Forwarded-For", "10.213.84.10");

		assertThat(response.json().get("remoteAddr").asText()).isEqualTo("127.0.0.1");
	}

	@Test
	void directAccessIsRateLimitedByTheRealPeerAddress() {
		for (int i = 0; i < 5; i++) {
			assertThat(client.login(RealHttpTestClient.uniqueEmail("direct"), "wrong-password",
					"X-Forwarded-For", "198.51.100." + i).status()).isEqualTo(401);
		}

		Response rejected = client.login(RealHttpTestClient.uniqueEmail("direct"), "wrong-password",
				"X-Forwarded-For", "198.51.100.99");

		assertThat(rejected.status()).isEqualTo(429);
		assertThat(rejected.header("Retry-After")).isNotBlank();
	}

}
