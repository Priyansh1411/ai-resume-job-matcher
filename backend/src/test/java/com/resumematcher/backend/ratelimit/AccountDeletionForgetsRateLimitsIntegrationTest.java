package com.resumematcher.backend.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;

import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import com.resumematcher.backend.testsupport.TestAuthSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

/**
 * Through the real filter chain and a committed deletion: the deleted
 * account's per-user request budget leaves the rate limiter's memory, and
 * another account's stays.
 */
@DirtiesContext // its own context (rate limiting on); closed afterwards, freeing its connection pool
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
		"rate-limit.enabled=true",
		"rate-limit.auth-register.requests-per-minute=1000",
		"rate-limit.general.requests-per-minute=1000",
		"rate-limit.auth-login-per-account.requests-per-minute=1000"
})
class AccountDeletionForgetsRateLimitsIntegrationTest extends AbstractMySqlIntegrationTest {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private RateLimiterService rateLimiterService;

	@Test
	void deletingAnAccountRemovesItsPerUserBudgetOnly() throws Exception {
		String other = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes").header("Authorization", other))
				.andExpect(MockMvcResultMatchers.status().isOk());
		Set<String> beforeDeleted = rateLimiterService.storedKeysForTesting(RateLimitTier.GENERAL);

		String deleted = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes").header("Authorization", deleted))
				.andExpect(MockMvcResultMatchers.status().isOk());
		Set<String> added = new HashSet<>(rateLimiterService.storedKeysForTesting(RateLimitTier.GENERAL));
		added.removeAll(beforeDeleted);
		assertThat(added).as("the deleted account's own general-tier entry").hasSize(1);
		String deletedKey = added.iterator().next();

		// The deletion request itself draws on the same general budget (it is
		// under /api/account), so the entry exists right up to the deletion.
		mockMvc.perform(MockMvcRequestBuilders.delete("/api/account").header("Authorization", deleted)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"confirmation\":\"DELETE\",\"currentPassword\":\"correct-horse-battery-staple\"}"))
				.andExpect(MockMvcResultMatchers.status().isNoContent());

		Set<String> after = rateLimiterService.storedKeysForTesting(RateLimitTier.GENERAL);
		assertThat(after).doesNotContain(deletedKey);
		assertThat(after).containsAll(beforeDeleted);
	}

}
