package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import com.resumematcher.backend.extraction.ResumeTextExtractionService;
import com.resumematcher.backend.profile.ResumeProfileExtractor;
import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import com.resumematcher.backend.testsupport.SyntheticDocuments;
import com.resumematcher.backend.testsupport.TestAuthSupport;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * An account deleted part-way through one of its uploads, at the two points
 * where the upload has already written rows and still has more to write. The
 * upload is not one transaction: each save is its own, on a detached entity,
 * so a save after the deletion would insert its row again if nothing stopped
 * it. The foreign keys do (resumes to users, profiles and skills to resumes),
 * so the deleted account's data is never re-created and no resume is left
 * without an owner.
 *
 * <p>The deletion is sent as a separate request on another thread, as a
 * concurrent one would be, and the upload carries on once it has returned.
 * Its own Spring context: the spies replace beans.
 */
// Closed after this class rather than cached: its context is used by no other
// class, and every cached context keeps its own pool of MySQL connections open
// on the one shared server, whose connection limit the suite is close to.
@DirtiesContext
@SpringBootTest
@AutoConfigureMockMvc
class AccountDeletionDuringUploadIntegrationTest extends AbstractMySqlIntegrationTest {

	private static final String PASSWORD = "correct-horse-battery-staple";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private JwtService jwtService;

	@MockitoSpyBean
	private ResumeTextExtractionService resumeTextExtractionService;

	@MockitoSpyBean
	private ResumeProfileExtractor resumeProfileExtractor;

	private final ExecutorService otherRequest = Executors.newSingleThreadExecutor();

	private int ownerlessBefore;

	@BeforeEach
	void countOwnerlessResumes() {
		ownerlessBefore = count("SELECT COUNT(*) FROM resumes WHERE owner_id IS NULL");
	}

	@AfterEach
	void resetSpies() {
		reset(resumeTextExtractionService, resumeProfileExtractor);
		otherRequest.shutdownNow();
	}

	@Test
	void aDeletionAfterTheResumeRowIsWrittenIsNotUndoneByTheUploadsLaterSaves() throws Exception {
		String auth = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		String userId = userIdOf(auth);
		// Text extraction runs after the resume row is inserted and before it is
		// saved twice more (with the text, then the status).
		doAnswer(invocation -> {
			deleteAccountInAnotherRequest(auth);
			return invocation.callRealMethod();
		}).when(resumeTextExtractionService).extractText(any(), any());

		int status = uploadStatus(auth);

		// The next save finds no row, tries to insert it again, and the foreign
		// key to users refuses: the upload fails (500, a known limitation tracked
		// for upload hardening) and stores nothing.
		assertThat(status).isEqualTo(500);
		assertNothingLeftFor(userId);
	}

	@Test
	void aDeletionAfterTheProfileRowIsWrittenIsNotUndoneByTheSkillOrProfileSaves() throws Exception {
		String auth = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		String userId = userIdOf(auth);
		// Profile extraction runs after the profile row is inserted and before its
		// skills are inserted and the profile is saved again.
		doAnswer(invocation -> {
			deleteAccountInAnotherRequest(auth);
			return invocation.callRealMethod();
		}).when(resumeProfileExtractor).extract(any());

		int status = uploadStatus(auth);

		// The skill inserts and the profile's re-insert are refused by the
		// foreign keys to resumes.
		assertThat(status).isEqualTo(500);
		assertNothingLeftFor(userId);
	}

	private void deleteAccountInAnotherRequest(String auth) throws Exception {
		int status = otherRequest.submit(() -> mockMvc.perform(
						AccountDeletionIntegrationTest.deleteRequest(auth, PASSWORD, "DELETE"))
				.andReturn().getResponse().getStatus())
				.get(60, TimeUnit.SECONDS);
		assertThat(status).isEqualTo(204);
	}

	private void assertNothingLeftFor(String userId) {
		assertThat(count("SELECT COUNT(*) FROM users WHERE id = ?", userId)).isZero();
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id = ?", userId)).isZero();
		assertThat(count("SELECT COUNT(*) FROM resumes r WHERE r.owner_id IS NOT NULL"
				+ " AND NOT EXISTS (SELECT 1 FROM users u WHERE u.id = r.owner_id)")).isZero();
		assertThat(count("SELECT COUNT(*) FROM resume_profiles p"
				+ " WHERE NOT EXISTS (SELECT 1 FROM resumes r WHERE r.id = p.resume_id)")).isZero();
		assertThat(count("SELECT COUNT(*) FROM resume_skills s"
				+ " WHERE NOT EXISTS (SELECT 1 FROM resumes r WHERE r.id = s.resume_id)")).isZero();
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id IS NULL")).isEqualTo(ownerlessBefore);
	}

	private int uploadStatus(String auth) throws Exception {
		MockMultipartFile file = new MockMultipartFile("file", "resume.pdf", "application/pdf",
				SyntheticDocuments.createSamplePdf("Jane Doe\njane.doe@example.com\nSkilled in Java, Docker and MySQL."));
		return mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file)
						.header("Authorization", auth))
				.andReturn().getResponse().getStatus();
	}

	private String userIdOf(String auth) {
		return jwtService.validateAndGetClaims(auth.substring(7)).orElseThrow().userId();
	}

	private int count(String sql, Object... args) {
		Integer result = jdbcTemplate.queryForObject(sql, Integer.class, args);
		return result == null ? 0 : result;
	}

}
