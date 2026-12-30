package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.reset;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import com.resumematcher.backend.testsupport.SyntheticDocuments;
import com.resumematcher.backend.testsupport.TestAuthSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

/**
 * Account deletion is all or nothing. The revocation step runs after the
 * account's resumes have already been deleted inside the transaction, so
 * making it fail proves those deletions are rolled back, not committed.
 *
 * <p>Its own Spring context (the spy replaces a bean), not {@code @Transactional}:
 * the deletion's own transaction must really roll back.
 */
// Closed after this class rather than cached: its context is used by no other
// class, and every cached context keeps its own pool of MySQL connections open
// on the one shared server, whose connection limit the suite is close to.
@DirtiesContext
@SpringBootTest
@AutoConfigureMockMvc
class AccountDeletionRollbackIntegrationTest extends AbstractMySqlIntegrationTest {

	private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private JwtService jwtService;

	@MockitoSpyBean
	private TokenRevocationService tokenRevocationService;

	@AfterEach
	void resetSpy() {
		reset(tokenRevocationService);
	}

	@Test
	void aFailureAfterTheResumesWereDeletedRollsBackEverything() throws Exception {
		String auth = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		String userId = jwtService.validateAndGetClaims(auth.substring(7)).orElseThrow().userId();
		String resumeId = upload(auth);
		doThrow(new RevocationStatusUnavailableException("store failed",
				new DataAccessResourceFailureException("database unreachable")))
				.when(tokenRevocationService).revoke(any());

		mockMvc.perform(AccountDeletionIntegrationTest.deleteRequest(auth, "correct-horse-battery-staple", "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isServiceUnavailable())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error")
						.value("Your account could not be deleted right now. Please try again shortly."))
				.andExpect(MockMvcResultMatchers.content().string(org.hamcrest.Matchers.not(
						org.hamcrest.Matchers.containsString("database unreachable"))));

		assertThat(count("SELECT COUNT(*) FROM users WHERE id = ?", userId)).isEqualTo(1);
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE id = ? AND owner_id = ?", resumeId, userId))
				.isEqualTo(1);
		assertThat(count("SELECT COUNT(*) FROM resume_profiles WHERE resume_id = ?", resumeId)).isEqualTo(1);
		assertThat(count("SELECT COUNT(*) FROM resume_skills WHERE resume_id = ?", resumeId)).isPositive();

		// Nothing was lost: once the failure clears, the session still works and
		// the same request deletes everything.
		reset(tokenRevocationService);
		mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes/" + resumeId + "/profile")
						.header("Authorization", auth))
				.andExpect(MockMvcResultMatchers.status().isOk());
		mockMvc.perform(AccountDeletionIntegrationTest.deleteRequest(auth, "correct-horse-battery-staple", "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isNoContent());
		assertThat(count("SELECT COUNT(*) FROM users WHERE id = ?", userId)).isZero();
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE id = ?", resumeId)).isZero();
	}

	private String upload(String auth) throws Exception {
		MockMultipartFile file = new MockMultipartFile("file", "resume.pdf", "application/pdf",
				SyntheticDocuments.createSamplePdf("Jane Doe\njane.doe@example.com\nSkilled in Java and MySQL."));
		String body = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file)
						.header("Authorization", auth))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andReturn().getResponse().getContentAsString();
		return OBJECT_MAPPER.readTree(body).get("id").asText();
	}

	private int count(String sql, Object... args) {
		Integer result = jdbcTemplate.queryForObject(sql, Integer.class, args);
		return result == null ? 0 : result;
	}

}
