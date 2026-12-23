package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.resumematcher.backend.repository.UserRepository;
import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Several registrations for the same email arriving at once can all pass
 * AuthService's up-front "does this email exist?" check before any of them
 * inserts; MySQL's uq_users_email constraint then rejects all but one. Before
 * the fix, every loser surfaced as an unhandled DataIntegrityViolationException
 * (HTTP 500 - 7 of 8 in the fresh-environment E2E run). This drives the real
 * service against the real database and constraint from several threads at
 * once, released together, and requires exactly one account to be created
 * with every other request reported as a duplicate.
 *
 * Deliberately not @Transactional: each registration must commit for real, the
 * way concurrent HTTP requests do, or the constraint would never be contested.
 */
@SpringBootTest
class ConcurrentRegistrationIntegrationTest extends AbstractMySqlIntegrationTest {

	private static final int CONCURRENT_REQUESTS = 8;

	@Autowired
	private AuthService authService;

	@Autowired
	private UserRepository userRepository;

	private final String email = "race-" + UUID.randomUUID() + "@example.com";

	@AfterEach
	void removeTheCreatedAccount() {
		userRepository.findByEmail(email).ifPresent(userRepository::delete);
	}

	@Test
	void concurrentRegistrationsForOneEmailCreateExactlyOneAccountAndReportTheRestAsDuplicates() throws Exception {
		CountDownLatch startGate = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(CONCURRENT_REQUESTS);
		List<Future<String>> outcomes = new ArrayList<>();
		try {
			Callable<String> register = () -> {
				startGate.await();
				try {
					authService.register(email, "correct-horse-battery-staple");
					return "created";
				} catch (DuplicateEmailException e) {
					return "duplicate";
				}
			};
			for (int i = 0; i < CONCURRENT_REQUESTS; i++) {
				outcomes.add(executor.submit(register));
			}
			startGate.countDown();

			List<String> results = new ArrayList<>();
			for (Future<String> outcome : outcomes) {
				// Any other exception (the old DataIntegrityViolationException) fails
				// the test here, wrapped in an ExecutionException.
				results.add(outcome.get(60, TimeUnit.SECONDS));
			}

			assertThat(results).containsOnly("created", "duplicate");
			assertThat(results).filteredOn("created"::equals).hasSize(1);
			assertThat(userRepository.findByEmail(email)).isPresent();
		} finally {
			executor.shutdownNow();
		}
	}
}
