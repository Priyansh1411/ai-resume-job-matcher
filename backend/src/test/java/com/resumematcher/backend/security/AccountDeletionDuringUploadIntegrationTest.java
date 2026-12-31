package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import com.resumematcher.backend.extraction.ResumeTextExtractionService;
import com.resumematcher.backend.profile.ResumeProfileExtractionService;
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
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * An account deleted part-way through one of its uploads.
 *
 * <p>Until Batch 1 the upload wrote its rows one at a time, and a deletion
 * between two of those writes made the next one fail on a foreign key: 500,
 * with nothing stored. Since P0-4 the upload parses everything first and then
 * writes in one transaction that share-locks the owner's row before
 * inserting. So a deletion while the document is being parsed makes the
 * upload answer 401 with nothing written, and a deletion while the upload is
 * writing waits for it and then deletes the new rows too. Either way no row
 * survives the account, and no resume is left without an owner.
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

	@MockitoSpyBean
	private ResumeProfileExtractionService resumeProfileExtractionService;

	private final ExecutorService otherRequest = Executors.newSingleThreadExecutor();

	private int ownerlessBefore;

	@BeforeEach
	void countOwnerlessResumes() {
		ownerlessBefore = count("SELECT COUNT(*) FROM resumes WHERE owner_id IS NULL");
	}

	@AfterEach
	void resetSpies() {
		reset(resumeTextExtractionService, resumeProfileExtractor, resumeProfileExtractionService);
		otherRequest.shutdownNow();
	}

	@Test
	void aDeletionAfterTheResumeRowIsWrittenIsNotUndoneByTheUploadsLaterSaves() throws Exception {
		String auth = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		String userId = userIdOf(auth);
		// Deleted while the text is being extracted, on the parser thread.
		doAnswer(invocation -> {
			deleteAccountInAnotherRequest(auth);
			return invocation.callRealMethod();
		}).when(resumeTextExtractionService).extractText(any(), any(), any());

		int status = uploadStatus(auth);

		// Changed in Batch 1: 500 before (a foreign-key failure part-way through
		// the writes). The owner check under lock now finds no account before
		// anything is written.
		assertThat(status).isEqualTo(401);
		assertNothingLeftFor(userId);
	}

	@Test
	void aDeletionAfterTheProfileRowIsWrittenIsNotUndoneByTheSkillOrProfileSaves() throws Exception {
		String auth = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		String userId = userIdOf(auth);
		// Deleted while the profile is being computed, the last step before the
		// upload's transaction.
		doAnswer(invocation -> {
			deleteAccountInAnotherRequest(auth);
			return invocation.callRealMethod();
		}).when(resumeProfileExtractor).extract(any());

		int status = uploadStatus(auth);

		// Changed in Batch 1, as above: 401 instead of 500, nothing stored.
		assertThat(status).isEqualTo(401);
		assertNothingLeftFor(userId);
	}

	@Test
	void aDeletionWhileTheUploadIsWritingWaitsForItThenDeletesItsRows() throws Exception {
		String auth = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		String userId = userIdOf(auth);
		AtomicReference<Future<Integer>> deletion = new AtomicReference<>();
		AtomicBoolean finishedWhileUploadHeldTheLock = new AtomicBoolean(true);
		// Inside the upload's transaction: the owner's row is locked and the
		// resume row inserted, the profile not yet.
		doAnswer(invocation -> {
			deletion.set(otherRequest.submit(() -> mockMvc.perform(
							AccountDeletionIntegrationTest.deleteRequest(auth, PASSWORD, "DELETE"))
					.andReturn().getResponse().getStatus()));
			Thread.sleep(1_500);
			finishedWhileUploadHeldTheLock.set(deletion.get().isDone());
			return invocation.callRealMethod();
		}).when(resumeProfileExtractionService).store(any(), any());

		int uploadStatus = uploadStatus(auth);

		assertThat(uploadStatus).isEqualTo(201);
		assertThat(finishedWhileUploadHeldTheLock).as("the deletion waited for the upload's transaction").isFalse();
		assertThat(deletion.get().get(60, TimeUnit.SECONDS)).isEqualTo(204);
		assertNothingLeftFor(userId);
	}

	@Test
	void anUnrelatedDatabaseFailureIsStillA500AndRollsTheWholeUploadBack() throws Exception {
		// Only a missing account is answered 401: any other failure while
		// writing stays the generic 500, and nothing of the upload remains.
		String auth = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		String userId = userIdOf(auth);
		doAnswer(invocation -> {
			throw new DataAccessResourceFailureException("synthetic failure");
		}).when(resumeProfileExtractionService).store(any(), any());

		MockHttpServletResponse response = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload")
						.file(new MockMultipartFile("file", "resume.pdf", "application/pdf",
								SyntheticDocuments.createSamplePdf("Jane Doe\nSkilled in Java.")))
						.header("Authorization", auth))
				.andReturn().getResponse();

		assertThat(response.getStatus()).isEqualTo(500);
		assertThat(response.getContentAsString())
				.isEqualTo("{\"error\":\"An unexpected error occurred. Please try again.\"}");
		assertThat(count("SELECT COUNT(*) FROM users WHERE id = ?", userId)).isEqualTo(1);
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id = ?", userId)).isZero();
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
