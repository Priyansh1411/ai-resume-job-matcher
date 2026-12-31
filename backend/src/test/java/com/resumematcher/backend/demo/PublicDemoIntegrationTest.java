package com.resumematcher.backend.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.profile.ResumeProfileExtractionService;
import com.resumematcher.backend.repository.UserRepository;
import com.resumematcher.backend.security.AccountUnavailableException;
import com.resumematcher.backend.security.JwtService;
import com.resumematcher.backend.service.ResumeUploadWriter;
import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import com.resumematcher.backend.testsupport.SyntheticDocuments;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

/**
 * The public demo mode end to end, through the real filter chain and against
 * real MySQL: what it accepts, that the server (not the UI) enforces it, that
 * accounts expire seven days after registration at the exact microsecond, and
 * what an expired account can still do (nothing).
 */
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = "public-demo.enabled=true")
@DirtiesContext
class PublicDemoIntegrationTest extends AbstractMySqlIntegrationTest {

	private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();
	private static final String PASSWORD = "correct-horse-battery-staple";
	private static final String UNAUTHENTICATED = "Authentication is required to access this resource";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private JwtService jwtService;

	@Autowired
	private DemoSamples samples;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private ResumeUploadWriter resumeUploadWriter;

	@Autowired
	private ExpiredAccountService expiredAccountService;

	@Autowired
	private ResumeProfileExtractionService resumeProfileExtractionService;

	@Test
	void describesTheDemoWithoutSigningInAndNeverSendsTheSampleResumesText() throws Exception {
		String body = mockMvc.perform(MockMvcRequestBuilders.get("/api/demo"))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andExpect(MockMvcResultMatchers.jsonPath("$.enabled").value(true))
				.andExpect(MockMvcResultMatchers.jsonPath("$.retentionDays").value(7))
				.andExpect(MockMvcResultMatchers.jsonPath("$.sampleResumes.length()").value(3))
				.andExpect(MockMvcResultMatchers.jsonPath("$.sampleJobDescriptions.length()").value(3))
				.andReturn().getResponse().getContentAsString();
		JsonNode json = OBJECT_MAPPER.readTree(body);
		for (JsonNode resume : json.get("sampleResumes")) {
			assertThat(resume.properties()).extracting(java.util.Map.Entry::getKey).containsExactly("id", "title");
		}
		assertThat(json.get("sampleJobDescriptions").get(0).get("text").asText())
				.isEqualTo(samples.jobDescriptions().get(0).text());
	}

	@Test
	void anAccountExpiresSevenDaysAfterRegistrationInUtc() throws Exception {
		Instant before = Instant.now().truncatedTo(ChronoUnit.MICROS);
		Account account = register();
		Instant after = Instant.now();

		String body = mockMvc.perform(MockMvcRequestBuilders.get("/api/account").header("Authorization", account.authHeader()))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andExpect(MockMvcResultMatchers.jsonPath("$.email").value(account.email()))
				.andReturn().getResponse().getContentAsString();
		Instant expiresAt = Instant.parse(OBJECT_MAPPER.readTree(body).get("expiresAt").asText());
		assertThat(expiresAt).isBetween(before.plus(Duration.ofDays(7)), after.plus(Duration.ofDays(7)));
		assertThat(OBJECT_MAPPER.readTree(body).get("expiresAt").asText()).endsWith("Z");
		LocalDateTime stored = jdbcTemplate.queryForObject("SELECT expires_at FROM users WHERE id = ?",
				LocalDateTime.class, account.userId());
		assertThat(stored.toInstant(ZoneOffset.UTC)).isEqualTo(expiresAt);
	}

	@Test
	void signingInAgainNeverExtendsTheExpiry() throws Exception {
		Account account = register();
		LocalDateTime first = expiresAt(account);

		login(account.email());
		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/samples/data-engineer")
						.header("Authorization", account.authHeader()))
				.andExpect(MockMvcResultMatchers.status().isCreated());

		assertThat(expiresAt(account)).isEqualTo(first);
	}

	@Test
	void uploadsAreRefusedBeforeTheFileIsReadAndNothingIsStored() throws Exception {
		Account account = register();
		MockMultipartFile file = new MockMultipartFile("file", "cv.pdf", "application/pdf",
				SyntheticDocuments.createSamplePdf("Jane Example jane@example.com Java Spring Boot"));

		mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file)
						.header("Authorization", account.authHeader()))
				.andExpect(MockMvcResultMatchers.status().isForbidden())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").value(DemoInputPolicy.UPLOADS_DISABLED));
		// Without signing in it is still 401, not a hint about the demo.
		mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file))
				.andExpect(MockMvcResultMatchers.status().isUnauthorized())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").value(UNAUTHENTICATED));

		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id = ?", account.userId())).isZero();
	}

	@Test
	void aSampleResumeIsStoredAndMatchedLikeAnUploadedOne() throws Exception {
		Account account = register();
		String resumeId = addSample(account, "backend-engineer");

		assertThat(jdbcTemplate.queryForObject("SELECT CONCAT_WS('|', content_type, processing_status, owner_id) "
				+ "FROM resumes WHERE id = ?", String.class, resumeId))
				.isEqualTo("text/plain|COMPLETED|" + account.userId());
		assertThat(count("SELECT COUNT(*) FROM resume_profiles WHERE resume_id = ?", resumeId)).isEqualTo(1);
		mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes").header("Authorization", account.authHeader()))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andExpect(MockMvcResultMatchers.jsonPath("$.resumes[0].id").value(resumeId));

		mockMvc.perform(match(account, resumeId, samples.jobDescriptions().get(0).text()))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andExpect(MockMvcResultMatchers.jsonPath("$.matchScorePercentage").isNumber())
				.andExpect(MockMvcResultMatchers.jsonPath("$.matchingMode").value("KEYWORD"));
		// Only line endings and surrounding space may differ.
		mockMvc.perform(match(account, resumeId, "\r\n" + samples.jobDescriptions().get(0).text().replace("\n", "\r\n")))
				.andExpect(MockMvcResultMatchers.status().isOk());
	}

	@Test
	void onlyTheSampleJobDescriptionsAreAccepted() throws Exception {
		Account account = register();
		String resumeId = addSample(account, "data-engineer");
		// Valid as a job description anywhere else: long enough, plain text.
		String other = "Senior Java Engineer at Example Corp. Requirements: Java, Spring Boot, MySQL, Docker. "
				+ "Contact jane@example.com to apply.";

		mockMvc.perform(match(account, resumeId, other))
				.andExpect(MockMvcResultMatchers.status().isForbidden())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").value(DemoInputPolicy.SAMPLE_JOB_DESCRIPTIONS_ONLY));
		mockMvc.perform(match(account, resumeId, samples.jobDescriptions().get(1).text() + "\nAlso: Rust"))
				.andExpect(MockMvcResultMatchers.status().isForbidden());
		mockMvc.perform(analysis(account, resumeId, other))
				.andExpect(MockMvcResultMatchers.status().isForbidden())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").value(DemoInputPolicy.SAMPLE_JOB_DESCRIPTIONS_ONLY));
		// A sample gets past the demo check, then analysis is off as everywhere else.
		mockMvc.perform(analysis(account, resumeId, samples.jobDescriptions().get(1).text()))
				.andExpect(MockMvcResultMatchers.status().isServiceUnavailable());
	}

	@Test
	void anUnknownSampleIsNotFoundAndAddingOneNeedsASignIn() throws Exception {
		Account account = register();
		for (String id : new String[] {"nope", "BACKEND-ENGINEER", "backend-engineer.."}) {
			mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/samples/" + id)
							.header("Authorization", account.authHeader()))
					.andExpect(MockMvcResultMatchers.status().isNotFound());
		}
		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/samples/backend-engineer"))
				.andExpect(MockMvcResultMatchers.status().isUnauthorized());
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id = ?", account.userId())).isZero();
	}

	@Test
	void anExpiredAccountsTokensAndPasswordStopWorkingAtOnce() throws Exception {
		Account account = register();
		addSample(account, "backend-engineer");
		expire(account);

		for (var request : new org.springframework.test.web.servlet.RequestBuilder[] {
				MockMvcRequestBuilders.get("/api/resumes").header("Authorization", account.authHeader()),
				MockMvcRequestBuilders.get("/api/account").header("Authorization", account.authHeader()),
				MockMvcRequestBuilders.post("/api/resumes/samples/pastry-chef").header("Authorization", account.authHeader())}) {
			mockMvc.perform(request)
					.andExpect(MockMvcResultMatchers.status().isUnauthorized())
					.andExpect(MockMvcResultMatchers.jsonPath("$.error").value(UNAUTHENTICATED));
		}
		mockMvc.perform(loginRequest(account.email(), PASSWORD))
				.andExpect(MockMvcResultMatchers.status().isUnauthorized())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").value("Invalid email or password"));
		// Nothing was written for it.
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id = ?", account.userId())).isEqualTo(1);
	}

	@Test
	void expiryIsExactToTheMicrosecondOnMysql() {
		String userId = insertUser(LocalDateTime.parse("2027-03-01T12:00:00.000000"));
		LocalDateTime expiresAt = LocalDateTime.parse("2027-03-01T12:00:00");

		assertThat(userRepository.existsActiveById(userId, expiresAt.minusNanos(1_000))).isTrue();
		assertThat(userRepository.existsActiveById(userId, expiresAt)).isFalse();
		assertThat(userRepository.findExpiredIds(expiresAt.minusNanos(1_000), org.springframework.data.domain.Limit.of(1_000)))
				.doesNotContain(userId);
		assertThat(userRepository.findExpiredIds(expiresAt, org.springframework.data.domain.Limit.of(1_000)))
				.contains(userId);
		jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
	}

	@Test
	void anUploadTransactionForAnExpiredOwnerStoresNothing() {
		// The filter checked the account while it was active; it expired before
		// the write. The write re-checks under the row lock.
		String userId = insertUser(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1));
		String text = samples.resume("pastry-chef").orElseThrow().text();

		assertThatThrownBy(() -> resumeUploadWriter.store(userId, "sample.txt", "text/plain",
				text.getBytes(StandardCharsets.UTF_8).length, text, resumeProfileExtractionService.extract(text)))
				.isInstanceOf(AccountUnavailableException.class);
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id = ?", userId)).isZero();
		jdbcTemplate.update("DELETE FROM users WHERE id = ?", userId);
	}

	@Test
	void registeringTheEmailOfAnExpiredAccountStartsAFreshOneWithNoneOfTheOldData() throws Exception {
		Account old = register();
		String oldResume = addSample(old, "backend-engineer");
		expire(old);

		String authHeader = registerWithEmail(old.email(), "a-different-password-entirely");

		String newUserId = jwtService.validateAndGetClaims(authHeader.substring(7)).orElseThrow().userId();
		assertThat(newUserId).isNotEqualTo(old.userId());
		assertThat(count("SELECT COUNT(*) FROM users WHERE id = ?", old.userId())).isZero();
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE id = ?", oldResume)).isZero();
		assertThat(count("SELECT COUNT(*) FROM resume_profiles WHERE resume_id = ?", oldResume)).isZero();
		mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes").header("Authorization", authHeader))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andExpect(MockMvcResultMatchers.jsonPath("$.totalCount").value(0))
				.andExpect(MockMvcResultMatchers.jsonPath("$.resumes.length()").value(0));
		// The old token stays dead.
		mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes").header("Authorization", old.authHeader()))
				.andExpect(MockMvcResultMatchers.status().isUnauthorized());
	}

	@Test
	void anEmailIsFreeOnceItsExpiredHolderIsGoneWhoeverDeletedIt() {
		String expired = insertUser(LocalDateTime.now(ZoneOffset.UTC).minusMinutes(1));
		String expiredEmail = "direct-" + expired + "@example.test";
		String active = insertUser(LocalDateTime.now(ZoneOffset.UTC).plusDays(1));
		String activeEmail = "direct-" + active + "@example.test";

		assertThat(expiredAccountService.releaseEmailOfExpiredHolder(activeEmail)).isFalse();
		assertThat(count("SELECT COUNT(*) FROM users WHERE id = ?", active)).isEqualTo(1);
		assertThat(expiredAccountService.releaseEmailOfExpiredHolder(expiredEmail)).isTrue();
		assertThat(count("SELECT COUNT(*) FROM users WHERE id = ?", expired)).isZero();
		// Deleted by the cleanup between registration's lookup and this call.
		assertThat(expiredAccountService.releaseEmailOfExpiredHolder(expiredEmail)).isTrue();
		jdbcTemplate.update("DELETE FROM users WHERE id = ?", active);
	}

	@Test
	void registeringTheEmailOfAnActiveAccountIsStillAConflict() throws Exception {
		Account account = register();
		mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
						.content(OBJECT_MAPPER.writeValueAsString(new Credentials(account.email(), PASSWORD))))
				.andExpect(MockMvcResultMatchers.status().isConflict());
		assertThat(count("SELECT COUNT(*) FROM users WHERE id = ?", account.userId())).isEqualTo(1);
	}

	// --- helpers ---

	private record Account(String email, String userId, String authHeader) {
	}

	private record Credentials(String email, String password) {
	}

	private record MatchBody(String jobDescription) {
	}

	private record AnalysisBody(String jobDescription, boolean externalAiConsent) {
	}

	private Account register() throws Exception {
		String email = "demo-" + UUID.randomUUID() + "@example.test";
		String authHeader = registerWithEmail(email, PASSWORD);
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

	private void login(String email) throws Exception {
		mockMvc.perform(loginRequest(email, PASSWORD)).andExpect(MockMvcResultMatchers.status().isOk());
	}

	private static org.springframework.test.web.servlet.RequestBuilder loginRequest(String email, String password)
			throws Exception {
		return MockMvcRequestBuilders.post("/api/auth/login").contentType(MediaType.APPLICATION_JSON)
				.content(OBJECT_MAPPER.writeValueAsString(new Credentials(email, password)));
	}

	private String addSample(Account account, String sampleId) throws Exception {
		String body = mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/samples/" + sampleId)
						.header("Authorization", account.authHeader()))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andExpect(MockMvcResultMatchers.jsonPath("$.processingStatus").value("COMPLETED"))
				.andReturn().getResponse().getContentAsString();
		return OBJECT_MAPPER.readTree(body).get("id").asText();
	}

	private static org.springframework.test.web.servlet.RequestBuilder match(Account account, String resumeId,
			String jobDescription) throws Exception {
		return MockMvcRequestBuilders.post("/api/resumes/" + resumeId + "/match")
				.header("Authorization", account.authHeader()).contentType(MediaType.APPLICATION_JSON)
				.content(OBJECT_MAPPER.writeValueAsString(new MatchBody(jobDescription)));
	}

	private static org.springframework.test.web.servlet.RequestBuilder analysis(Account account, String resumeId,
			String jobDescription) throws Exception {
		return MockMvcRequestBuilders.post("/api/resumes/" + resumeId + "/analysis")
				.header("Authorization", account.authHeader()).contentType(MediaType.APPLICATION_JSON)
				.content(OBJECT_MAPPER.writeValueAsString(new AnalysisBody(jobDescription, true)));
	}

	private void expire(Account account) {
		jdbcTemplate.update("UPDATE users SET expires_at = ? WHERE id = ?",
				LocalDateTime.now(ZoneOffset.UTC).minusSeconds(1), account.userId());
	}

	private LocalDateTime expiresAt(Account account) {
		return jdbcTemplate.queryForObject("SELECT expires_at FROM users WHERE id = ?", LocalDateTime.class,
				account.userId());
	}

	private String insertUser(LocalDateTime expiresAt) {
		String userId = UUID.randomUUID().toString();
		jdbcTemplate.update("INSERT INTO users (id, email, password_hash, expires_at) VALUES (?, ?, 'hash', ?)", userId,
				"direct-" + userId + "@example.test", expiresAt);
		return userId;
	}

	private int count(String sql, Object... args) {
		Integer value = jdbcTemplate.queryForObject(sql, Integer.class, args);
		return value == null ? 0 : value;
	}

}
