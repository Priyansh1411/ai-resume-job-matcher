package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import com.resumematcher.backend.testsupport.RealHttpTestClient;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Logout is atomic and idempotent end to end: the same token logged out many
 * times at once never produces a server error or a duplicate record. Each
 * request either wins the race (204) or arrives after the revocation is
 * visible and is rejected as unauthenticated (401) - both are correct.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class ConcurrentLogoutIntegrationTest extends AbstractMySqlIntegrationTest {

	@LocalServerPort
	private int port;

	@Autowired
	private JwtService jwtService;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Test
	void concurrentLogoutsOfOneTokenProduceOneRevocationAndNoErrors() throws Exception {
		RealHttpTestClient client = new RealHttpTestClient(port);
		String token = client.register(RealHttpTestClient.uniqueEmail("concurrent-logout"),
				"correct-horse-battery-staple").json().get("token").asText();
		JwtClaims claims = jwtService.validateAndGetClaims(token).orElseThrow();

		int threads = 8;
		ExecutorService executor = Executors.newFixedThreadPool(threads);
		CountDownLatch start = new CountDownLatch(1);
		List<Integer> statuses = new ArrayList<>();
		try {
			List<Future<Integer>> futures = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				futures.add(executor.submit(() -> {
					start.await();
					return client.postJson("/api/auth/logout", "", "Authorization", "Bearer " + token).status();
				}));
			}
			start.countDown();
			for (Future<Integer> future : futures) {
				statuses.add(future.get(30, TimeUnit.SECONDS));
			}
		} finally {
			executor.shutdownNow();
		}

		assertThat(statuses).allMatch(status -> status == 204 || status == 401);
		assertThat(statuses).contains(204);
		Integer rows = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM revoked_tokens WHERE issuer = ? AND token_id = ?",
				Integer.class, claims.issuer(), claims.tokenId());
		assertThat(rows).isEqualTo(1);
		assertThat(client.postJson("/api/auth/logout", "", "Authorization", "Bearer " + token).status())
				.isEqualTo(401);
	}

}
