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
import java.util.concurrent.atomic.AtomicBoolean;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import com.resumematcher.backend.testsupport.SyntheticDocuments;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

/**
 * {@code DELETE /api/account} end to end, through the real filter chain and
 * against real MySQL: what it requires, what it deletes, which sessions it
 * ends, and that it never touches another account.
 *
 * <p>Deliberately not {@code @Transactional}: the deletion's own transaction
 * must commit for the checks below to mean anything, so every test uses its
 * own freshly registered accounts instead of a rollback.
 */
@SpringBootTest
@AutoConfigureMockMvc
class AccountDeletionIntegrationTest extends AbstractMySqlIntegrationTest {

	private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
	private static final String PASSWORD = "correct-horse-battery-staple";
	private static final String UNAUTHENTICATED = "Authentication is required to access this resource";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private JwtService jwtService;

	@Test
	void requiresAValidToken() throws Exception {
		mockMvc.perform(deleteRequest(null, PASSWORD, "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isUnauthorized())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").value(UNAUTHENTICATED));
		mockMvc.perform(deleteRequest("Bearer not-a-real-token", PASSWORD, "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isUnauthorized())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").value(UNAUTHENTICATED));
	}

	@Test
	void deletesTheAccountAndEverythingStoredForIt() throws Exception {
		Account account = register();
		String first = upload(account.authHeader());
		String second = upload(account.authHeader());
		// The resumes really have profiles and skills to delete.
		assertThat(countWhereResumeIn("resume_profiles", first, second)).isEqualTo(2);
		assertThat(countWhereResumeIn("resume_skills", first, second)).isPositive();

		mockMvc.perform(deleteRequest(account.authHeader(), PASSWORD, "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isNoContent())
				.andExpect(MockMvcResultMatchers.content().string(""));

		assertThat(count("SELECT COUNT(*) FROM users WHERE id = ?", account.userId())).isZero();
		assertThat(count("SELECT COUNT(*) FROM users WHERE email = ?", account.email())).isZero();
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id = ?", account.userId())).isZero();
		assertThat(countWhereResumeIn("resumes", first, second)).isZero();
		assertThat(countWhereResumeIn("resume_profiles", first, second)).isZero();
		assertThat(countWhereResumeIn("resume_skills", first, second)).isZero();
		// The token used is also recorded as revoked, like a logout.
		assertThat(count("SELECT COUNT(*) FROM revoked_tokens WHERE token_id = ?", tokenId(account.authHeader())))
				.isEqualTo(1);
	}

	@Test
	void endsEverySessionOfTheAccountNotOnlyTheOneUsed() throws Exception {
		Account account = register();
		String resumeId = upload(account.authHeader());
		String secondSession = login(account.email(), PASSWORD);
		String thirdSession = login(account.email(), PASSWORD);

		mockMvc.perform(deleteRequest(secondSession, PASSWORD, "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isNoContent());

		// Only the token used was recorded as revoked; the others are refused
		// because their account no longer exists.
		assertThat(count("SELECT COUNT(*) FROM revoked_tokens WHERE token_id = ?", tokenId(account.authHeader())))
				.isZero();
		for (String session : List.of(account.authHeader(), secondSession, thirdSession)) {
			mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes").header("Authorization", session))
					.andExpect(MockMvcResultMatchers.status().isUnauthorized())
					.andExpect(MockMvcResultMatchers.jsonPath("$.error").value(UNAUTHENTICATED));
			mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes/" + resumeId + "/profile")
							.header("Authorization", session))
					.andExpect(MockMvcResultMatchers.status().isUnauthorized());
			mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(sampleFile())
							.header("Authorization", session))
					.andExpect(MockMvcResultMatchers.status().isUnauthorized());
			mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/logout").header("Authorization", session))
					.andExpect(MockMvcResultMatchers.status().isUnauthorized());
			mockMvc.perform(deleteRequest(session, PASSWORD, "DELETE"))
					.andExpect(MockMvcResultMatchers.status().isUnauthorized());
		}
		// The refused upload created nothing.
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id = ?", account.userId())).isZero();
	}

	@Test
	void anIncorrectPasswordDeletesNothingAndTheSessionKeepsWorking() throws Exception {
		Account account = register();
		String resumeId = upload(account.authHeader());

		mockMvc.perform(deleteRequest(account.authHeader(), "not-the-password", "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isForbidden())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").value("Current password is incorrect"));

		assertIntact(account, resumeId);
	}

	@Test
	void aPasswordLongerThan72BytesIsIncorrectEvenWhenItsFirst72BytesMatch() throws Exception {
		// BCrypt reads only the first 72 bytes, so without the explicit check this
		// value would be accepted for an account whose password is its prefix.
		String password = "p".repeat(72);
		Account account = register(password);
		String resumeId = upload(account.authHeader());

		mockMvc.perform(deleteRequest(account.authHeader(), password + "-and-more", "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isForbidden())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").value("Current password is incorrect"));
		assertIntact(account, resumeId);

		mockMvc.perform(deleteRequest(account.authHeader(), password, "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isNoContent());
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "delete", "Delete", "DELETE ", " DELETE", "DELETE MY ACCOUNT", "yes", "true" })
	void theConfirmationMustBeExactlyDelete(String confirmation) throws Exception {
		Account account = register();
		String resumeId = upload(account.authHeader());

		mockMvc.perform(deleteRequest(account.authHeader(), PASSWORD, confirmation))
				.andExpect(MockMvcResultMatchers.status().isBadRequest())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error")
						.value("Type DELETE to confirm that the account should be permanently deleted"));

		assertIntact(account, resumeId);
	}

	@Test
	void aMissingConfirmationPasswordOrBodyIsRefused() throws Exception {
		Account account = register();
		String resumeId = upload(account.authHeader());

		mockMvc.perform(MockMvcRequestBuilders.delete("/api/account").header("Authorization", account.authHeader())
						.contentType(MediaType.APPLICATION_JSON).content("{\"currentPassword\":\"" + PASSWORD + "\"}"))
				.andExpect(MockMvcResultMatchers.status().isBadRequest())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error")
						.value("Type DELETE to confirm that the account should be permanently deleted"));
		mockMvc.perform(deleteRequest(account.authHeader(), "   ", "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isBadRequest())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").value("Current password must not be blank"));
		mockMvc.perform(MockMvcRequestBuilders.delete("/api/account").header("Authorization", account.authHeader()))
				.andExpect(MockMvcResultMatchers.status().isBadRequest());

		assertIntact(account, resumeId);
	}

	@Test
	void deletingOneAccountNeverTouchesAnotherAccount() throws Exception {
		Account alice = register();
		Account bob = register();
		upload(alice.authHeader());
		String bobsResume = upload(bob.authHeader());

		// There is no way to name another account: Alice's token with Bob's
		// password is just an incorrect password for Alice's account.
		mockMvc.perform(deleteRequest(alice.authHeader(), "bobs-password-is-not-alices", "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isForbidden());

		mockMvc.perform(deleteRequest(alice.authHeader(), PASSWORD, "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isNoContent());

		assertIntact(bob, bobsResume);
		mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes/" + bobsResume + "/profile")
						.header("Authorization", bob.authHeader()))
				.andExpect(MockMvcResultMatchers.status().isOk());
		// And Alice's ended session can't reach Bob's resume either.
		mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes/" + bobsResume + "/profile")
						.header("Authorization", alice.authHeader()))
				.andExpect(MockMvcResultMatchers.status().isUnauthorized());
	}

	@Test
	void theEmailCanRegisterAgainAsANewAccountThatOldTokensCannotReach() throws Exception {
		Account account = register();
		upload(account.authHeader());

		mockMvc.perform(deleteRequest(account.authHeader(), PASSWORD, "DELETE"))
				.andExpect(MockMvcResultMatchers.status().isNoContent());

		mockMvc.perform(loginRequest(account.email(), PASSWORD))
				.andExpect(MockMvcResultMatchers.status().isUnauthorized());

		String newSession = registerWithEmail(account.email(), PASSWORD);
		String newUserId = jdbcTemplate.queryForObject("SELECT id FROM users WHERE email = ?", String.class,
				account.email());
		assertThat(newUserId).isNotEqualTo(account.userId());

		mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes").header("Authorization", newSession))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andExpect(MockMvcResultMatchers.jsonPath("$.totalCount").value(0));
		mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes").header("Authorization", account.authHeader()))
				.andExpect(MockMvcResultMatchers.status().isUnauthorized());
	}

	@Test
	void concurrentDeletionsOfTheSameAccountDeleteItExactlyOnce() throws Exception {
		Account account = register();
		upload(account.authHeader());
		String otherSession = login(account.email(), PASSWORD);

		int threads = 4;
		ExecutorService executor = Executors.newFixedThreadPool(threads);
		CountDownLatch start = new CountDownLatch(1);
		try {
			List<Future<Integer>> results = new ArrayList<>();
			for (int i = 0; i < threads; i++) {
				String session = i % 2 == 0 ? account.authHeader() : otherSession;
				Callable<Integer> attempt = () -> {
					start.await();
					return mockMvc.perform(deleteRequest(session, PASSWORD, "DELETE"))
							.andReturn().getResponse().getStatus();
				};
				results.add(executor.submit(attempt));
			}
			start.countDown();
			List<Integer> statuses = new ArrayList<>();
			for (Future<Integer> result : results) {
				statuses.add(result.get(60, TimeUnit.SECONDS));
			}

			// One deletion; every other attempt finds the account gone (before or
			// after waiting for the first one's row lock) and is told the session ended.
			assertThat(statuses).containsOnly(204, 401);
			assertThat(statuses).filteredOn(status -> status == 204).hasSize(1);
		} finally {
			executor.shutdownNow();
		}
		assertThat(count("SELECT COUNT(*) FROM users WHERE id = ?", account.userId())).isZero();
	}

	@Test
	void uploadsRacingTheDeletionLeaveNothingBehindAndNoResumeWithoutAnOwner() throws Exception {
		int ownerlessBefore = count("SELECT COUNT(*) FROM resumes WHERE owner_id IS NULL");
		Account account = register();
		String existing = upload(account.authHeader());

		// Each uploader keeps uploading until the deletion has returned, then
		// uploads once more, so uploads are in flight throughout the deletion.
		int uploaders = 3;
		ExecutorService executor = Executors.newFixedThreadPool(uploaders);
		CountDownLatch uploading = new CountDownLatch(uploaders);
		AtomicBoolean deletionReturned = new AtomicBoolean();
		List<UploadAttempt> attempts = new ArrayList<>();
		int deletionStatus;
		try {
			List<Future<List<UploadAttempt>>> results = new ArrayList<>();
			for (int i = 0; i < uploaders; i++) {
				Callable<List<UploadAttempt>> uploader = () -> {
					List<UploadAttempt> own = new ArrayList<>();
					own.add(attemptUpload(account.authHeader()));
					uploading.countDown();
					boolean last = false;
					while (!last && own.size() < 200) {
						last = deletionReturned.get();
						own.add(attemptUpload(account.authHeader()));
					}
					return own;
				};
				results.add(executor.submit(uploader));
			}
			assertThat(uploading.await(60, TimeUnit.SECONDS)).isTrue();
			deletionStatus = mockMvc.perform(deleteRequest(account.authHeader(), PASSWORD, "DELETE"))
					.andReturn().getResponse().getStatus();
			deletionReturned.set(true);
			for (Future<List<UploadAttempt>> result : results) {
				attempts.addAll(result.get(60, TimeUnit.SECONDS));
			}
		} finally {
			executor.shutdownNow();
		}

		assertThat(deletionStatus).isEqualTo(204);
		// An upload either finished before the deletion took the account's row
		// lock (201, and its resume was then deleted with the account), or was
		// refused with 401: at authentication once the account was gone, or, if
		// the account went while the upload was past authentication, when its
		// write found no account. Tightened in Batch 1 (P0-4): until then the
		// second case answered 500, which this assertion accepted; now any 500
		// fails it.
		assertThat(attempts).extracting(UploadAttempt::status).isSubsetOf(201, 401);
		// Every uploader's final upload started after the deletion returned.
		assertThat(attempts).extracting(UploadAttempt::status).contains(401);

		List<String> created = new ArrayList<>(List.of(existing));
		attempts.stream().map(UploadAttempt::resumeId).filter(id -> id != null).forEach(created::add);
		String[] createdIds = created.toArray(String[]::new);
		assertThat(count("SELECT COUNT(*) FROM users WHERE id = ?", account.userId())).isZero();
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id = ?", account.userId())).isZero();
		assertThat(countWhereResumeIn("resumes", createdIds)).isZero();
		assertThat(countWhereResumeIn("resume_profiles", createdIds)).isZero();
		assertThat(countWhereResumeIn("resume_skills", createdIds)).isZero();
		// Nothing anywhere points at a missing parent, and no resume lost its owner.
		assertThat(count("SELECT COUNT(*) FROM resumes r WHERE r.owner_id IS NOT NULL"
				+ " AND NOT EXISTS (SELECT 1 FROM users u WHERE u.id = r.owner_id)")).isZero();
		assertThat(count("SELECT COUNT(*) FROM resume_profiles p"
				+ " WHERE NOT EXISTS (SELECT 1 FROM resumes r WHERE r.id = p.resume_id)")).isZero();
		assertThat(count("SELECT COUNT(*) FROM resume_skills s"
				+ " WHERE NOT EXISTS (SELECT 1 FROM resumes r WHERE r.id = s.resume_id)")).isZero();
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id IS NULL")).isEqualTo(ownerlessBefore);
	}

	// --- helpers ---

	private record UploadAttempt(int status, String resumeId) {
	}

	/** One upload, whatever its outcome: the status, and the resume id if it was created. */
	private UploadAttempt attemptUpload(String authHeader) throws Exception {
		var response = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(sampleFile())
						.header("Authorization", authHeader))
				.andReturn().getResponse();
		String resumeId = response.getStatus() == 201
				? OBJECT_MAPPER.readTree(response.getContentAsString()).get("id").asText()
				: null;
		return new UploadAttempt(response.getStatus(), resumeId);
	}

	private record Account(String email, String userId, String authHeader) {
	}

	private Account register() throws Exception {
		return register(PASSWORD);
	}

	private Account register(String password) throws Exception {
		String email = "deletion-" + UUID.randomUUID() + "@example.com";
		String authHeader = registerWithEmail(email, password);
		return new Account(email, jwtService.validateAndGetClaims(authHeader.substring(7)).orElseThrow().userId(),
				authHeader);
	}

	private String registerWithEmail(String email, String password) throws Exception {
		String body = mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/register")
						.contentType(MediaType.APPLICATION_JSON)
						.content(OBJECT_MAPPER.writeValueAsString(new Credentials(email, password))))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andReturn().getResponse().getContentAsString();
		return "Bearer " + OBJECT_MAPPER.readTree(body).get("token").asText();
	}

	private String login(String email, String password) throws Exception {
		String body = mockMvc.perform(loginRequest(email, password))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andReturn().getResponse().getContentAsString();
		return "Bearer " + OBJECT_MAPPER.readTree(body).get("token").asText();
	}

	private static org.springframework.test.web.servlet.RequestBuilder loginRequest(String email, String password)
			throws Exception {
		return MockMvcRequestBuilders.post("/api/auth/login")
				.contentType(MediaType.APPLICATION_JSON)
				.content(OBJECT_MAPPER.writeValueAsString(new Credentials(email, password)));
	}

	private record Credentials(String email, String password) {
	}

	private String upload(String authHeader) throws Exception {
		String body = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(sampleFile())
						.header("Authorization", authHeader))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andReturn().getResponse().getContentAsString();
		JsonNode json = OBJECT_MAPPER.readTree(body);
		return json.get("id").asText();
	}

	private static MockMultipartFile sampleFile() throws Exception {
		return new MockMultipartFile("file", "resume.pdf", "application/pdf", SyntheticDocuments.createSamplePdf(
				"Jane Doe\njane.doe@example.com\nSkilled in Java, Docker and MySQL."));
	}

	static org.springframework.test.web.servlet.RequestBuilder deleteRequest(String authHeader, String password,
			String confirmation) throws Exception {
		var request = MockMvcRequestBuilders.delete("/api/account")
				.contentType(MediaType.APPLICATION_JSON)
				.content(OBJECT_MAPPER.writeValueAsString(new DeletionBody(password, confirmation)));
		return authHeader == null ? request : request.header("Authorization", authHeader);
	}

	private record DeletionBody(String currentPassword, String confirmation) {
	}

	/** The account, its resume, profile and skills are all still there, and its session still works. */
	private void assertIntact(Account account, String resumeId) throws Exception {
		assertThat(count("SELECT COUNT(*) FROM users WHERE id = ?", account.userId())).isEqualTo(1);
		assertThat(countWhereResumeIn("resumes", resumeId)).isEqualTo(1);
		assertThat(countWhereResumeIn("resume_profiles", resumeId)).isEqualTo(1);
		assertThat(countWhereResumeIn("resume_skills", resumeId)).isPositive();
		ResultActions list = mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes")
				.header("Authorization", account.authHeader()));
		list.andExpect(MockMvcResultMatchers.status().isOk())
				.andExpect(MockMvcResultMatchers.jsonPath("$.resumes[?(@.id == '" + resumeId + "')]").exists());
	}

	private int count(String sql, Object... args) {
		Integer result = jdbcTemplate.queryForObject(sql, Integer.class, args);
		return result == null ? 0 : result;
	}

	private int countWhereResumeIn(String table, String... resumeIds) {
		String column = table.equals("resumes") ? "id" : "resume_id";
		String placeholders = String.join(",", java.util.Collections.nCopies(resumeIds.length, "?"));
		return count("SELECT COUNT(*) FROM " + table + " WHERE " + column + " IN (" + placeholders + ")",
				(Object[]) resumeIds);
	}

	private String tokenId(String authHeader) {
		return jwtService.validateAndGetClaims(authHeader.substring(7)).orElseThrow().tokenId();
	}

}
