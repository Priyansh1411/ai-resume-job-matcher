package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

/**
 * The deletion's password check spends the same per-account budget as login,
 * so a stolen token can't be used to guess the account's password any faster
 * than the login form allows.
 *
 * <p>Its own Spring context with rate limiting on, as in
 * LoginPerAccountThrottlingIntegrationTest; every other budget is set high so
 * only the per-account one can trip.
 */
// Closed after this class rather than cached: its context is used by no other
// class, and every cached context keeps its own pool of MySQL connections open
// on the one shared server, whose connection limit the suite is close to.
@DirtiesContext
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
		"rate-limit.enabled=true",
		"rate-limit.auth-login.requests-per-minute=1000",
		"rate-limit.auth-register.requests-per-minute=1000",
		"rate-limit.general.requests-per-minute=1000",
		"rate-limit.auth-login-per-account.requests-per-minute=2",
})
class AccountDeletionThrottlingIntegrationTest extends AbstractMySqlIntegrationTest {

	private static final String PASSWORD = "correct-horse-battery-staple";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Test
	void passwordAttemptsAreLimitedPerAccountAndShareLoginsBudget() throws Exception {
		String email = "throttled-" + UUID.randomUUID() + "@example.com";
		String auth = register(email);

		// Registration doesn't spend the budget of 2; these two guesses do.
		mockMvc.perform(AccountDeletionIntegrationTest.deleteRequest(auth, "guess-1", "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isForbidden());
		mockMvc.perform(AccountDeletionIntegrationTest.deleteRequest(auth, "guess-2", "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isForbidden());
		mockMvc.perform(AccountDeletionIntegrationTest.deleteRequest(auth, "guess-3", "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isTooManyRequests())
				.andExpect(MockMvcResultMatchers.header().exists("Retry-After"))
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").value("Too many requests. Please try again later."));

		// The budget is login's too: logging in with the right password is now refused.
		mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/login")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
				.andExpect(MockMvcResultMatchers.status().isTooManyRequests());

		// Even the right password is refused until the budget refills, and nothing was deleted.
		mockMvc.perform(AccountDeletionIntegrationTest.deleteRequest(auth, PASSWORD, "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isTooManyRequests());
		Integer users = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE email = ?", Integer.class,
				email);
		assertThat(users).isEqualTo(1);
	}

	private String register(String email) throws Exception {
		String body = mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"email\":\"" + email + "\",\"password\":\"" + PASSWORD + "\"}"))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andReturn().getResponse().getContentAsString();
		return "Bearer " + new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).get("token").asText();
	}

}
