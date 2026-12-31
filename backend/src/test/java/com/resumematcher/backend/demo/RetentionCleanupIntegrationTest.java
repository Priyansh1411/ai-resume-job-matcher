package com.resumematcher.backend.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import com.resumematcher.backend.repository.ResumeRepository;
import com.resumematcher.backend.repository.UserRepository;
import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * The retention cleanup against real MySQL: what one run deletes (whole
 * expired accounts with everything they own, nothing else), what a dry run
 * reports, the per-run bound, idempotency, resumes without an owner, and how
 * it serialises with an upload and a manual deletion of the same account.
 *
 * <p>Everything here runs on the throwaway Testcontainers database and its
 * synthetic rows only. Each service under test is built here with the mode
 * and bounds it needs; nothing schedules it in this context.
 */
@SpringBootTest
@AutoConfigureMockMvc
class RetentionCleanupIntegrationTest extends AbstractMySqlIntegrationTest {

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private DataSource dataSource;

	@Autowired
	private UserRepository userRepository;

	@Autowired
	private ResumeRepository resumeRepository;

	@Autowired
	private AccountExpiryPolicy accountExpiryPolicy;

	@Autowired
	private ExpiredAccountService expiredAccountService;

	@Autowired
	private PlatformTransactionManager transactionManager;

	private final ExecutorService other = Executors.newFixedThreadPool(2);

	@BeforeEach
	void startFromNoExpiredAccounts() {
		// Leftovers of other tests in this shared synthetic database.
		cleanup("delete", "off", 1_000, 1_000).runOnce();
		assertThat(count("SELECT COUNT(*) FROM users WHERE expires_at <= ?", now())).isZero();
	}

	@AfterEach
	void stopThreads() {
		other.shutdownNow();
	}

	@Test
	void deletesExpiredAccountsWithEverythingTheyOwnAndNothingElse() {
		String expired = insertUser(now().minusMinutes(1));
		String expiredA = insertResume(expired);
		String expiredB = insertResume(expired);
		String expiredEmpty = insertUser(now().minusDays(3));
		String active = insertUser(now().plusMinutes(1));
		String activeResume = insertResume(active);
		String permanent = insertUser(null);
		String permanentResume = insertResume(permanent);
		String ownerless = insertResume(null);

		RetentionCleanupService.Report report = cleanup("delete", "off", 100, 10).runOnce();

		assertThat(report).isEqualTo(new RetentionCleanupService.Report(false, 2, 2,
				RetentionCleanupService.OwnerlessMode.OFF, 0, 0));
		assertThat(usersPresent(expired, expiredEmpty, active, permanent)).containsExactly(active, permanent);
		for (String table : new String[] {"resumes", "resume_profiles", "resume_skills"}) {
			String column = table.equals("resumes") ? "id" : "resume_id";
			assertThat(count("SELECT COUNT(*) FROM " + table + " WHERE " + column + " IN (?, ?)", expiredA, expiredB))
					.as(table).isZero();
			assertThat(count("SELECT COUNT(*) FROM " + table + " WHERE " + column + " IN (?, ?, ?)", activeResume,
					permanentResume, ownerless)).as(table).isEqualTo(3);
		}

		// Idempotent: nothing left to do.
		assertThat(cleanup("delete", "off", 100, 10).runOnce().accounts()).isZero();
		jdbcTemplate.update("DELETE FROM resumes WHERE id = ?", ownerless);
	}

	@Test
	void aDryRunReportsCountsAndChangesNothing() {
		String first = insertUser(now().minusHours(1));
		insertResume(first);
		insertResume(first);
		String second = insertUser(now().minusHours(2));
		insertResume(second);
		String ownerless = insertResume(null);
		int ownerlessInDatabase = count("SELECT COUNT(*) FROM resumes WHERE owner_id IS NULL");
		String before = snapshot();

		RetentionCleanupService.Report report = cleanup("dry-run", "dry-run", 1, 1).runOnce();

		assertThat(report).isEqualTo(new RetentionCleanupService.Report(true, 2, 3,
				RetentionCleanupService.OwnerlessMode.DRY_RUN, ownerlessInDatabase, 0));
		assertThat(snapshot()).isEqualTo(before);

		cleanup("delete", "off", 100, 10).runOnce();
		jdbcTemplate.update("DELETE FROM resumes WHERE id = ?", ownerless);
	}

	@Test
	void eachRunIsBoundedAndTheNextOneContinues() {
		List<String> expired = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			expired.add(insertUser(now().minusMinutes(10 - i)));
		}
		RetentionCleanupService bounded = cleanup("delete", "off", 2, 2);

		assertThat(bounded.runOnce().accounts()).isEqualTo(4);
		// Oldest expiry first.
		assertThat(usersPresent(expired.toArray(String[]::new))).containsExactly(expired.get(4));
		assertThat(bounded.runOnce().accounts()).isEqualTo(1);
		assertThat(bounded.runOnce().accounts()).isZero();
	}

	@Test
	void resumesWithoutAnOwnerAreLeftAloneUnlessDeletionIsExplicitlyConfigured() {
		// This synthetic test database only: start with no ownerless resumes.
		jdbcTemplate.update("DELETE FROM resumes WHERE owner_id IS NULL");
		List<String> ownerless = new ArrayList<>();
		for (int i = 0; i < 5; i++) {
			ownerless.add(insertResume(null));
		}
		String owner = insertUser(null);
		String owned = insertResume(owner);

		assertThat(cleanup("delete", "off", 2, 2).runOnce().ownerlessResumes()).isZero();
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id IS NULL")).isEqualTo(5);
		assertThat(cleanup("delete", "dry-run", 2, 2).runOnce().ownerlessResumes()).isEqualTo(5);
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id IS NULL")).isEqualTo(5);

		RetentionCleanupService deleting = cleanup("delete", "delete", 2, 2);
		assertThat(deleting.runOnce().ownerlessResumes()).isEqualTo(4);
		assertThat(deleting.runOnce().ownerlessResumes()).isEqualTo(1);
		assertThat(deleting.runOnce().ownerlessResumes()).isZero();

		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id IS NULL")).isZero();
		assertThat(count("SELECT COUNT(*) FROM resume_profiles WHERE resume_id IN (" + placeholders(5) + ")",
				ownerless.toArray())).isZero();
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE id = ?", owned)).isEqualTo(1);
	}

	@Test
	void anUploadHoldingTheAccountsLockIsWaitedForAndItsResumeDeletedWithTheAccount() throws Exception {
		String userId = insertUser(now().minusMinutes(1));
		try (Connection upload = dataSource.getConnection()) {
			upload.setAutoCommit(false);
			// What ResumeUploadWriter does first: share-lock the owner's row.
			try (PreparedStatement lock = upload.prepareStatement("SELECT id FROM users WHERE id = ? FOR SHARE")) {
				lock.setString(1, userId);
				lock.executeQuery().close();
			}
			Future<RetentionCleanupService.Report> run = other.submit(() -> cleanup("delete", "off", 100, 10).runOnce());
			Thread.sleep(1_500);
			assertThat(run.isDone()).as("the cleanup waits for the upload's transaction").isFalse();
			try (PreparedStatement insert = upload.prepareStatement("INSERT INTO resumes (id, original_filename, "
					+ "content_type, file_size_bytes, extracted_text, processing_status, owner_id) "
					+ "VALUES (?, 'sample.txt', 'text/plain', 10, 'Synthetic', 'COMPLETED', ?)")) {
				insert.setString(1, UUID.randomUUID().toString());
				insert.setString(2, userId);
				insert.executeUpdate();
			}
			upload.commit();

			RetentionCleanupService.Report report = run.get(60, TimeUnit.SECONDS);
			assertThat(report.accounts()).isEqualTo(1);
			assertThat(report.resumesOfAccounts()).isEqualTo(1);
		}
		assertThat(count("SELECT COUNT(*) FROM users WHERE id = ?", userId)).isZero();
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id = ?", userId)).isZero();
	}

	@Test
	void anAccountDeletedByItsOwnerMeanwhileIsNotCountedAndNotAnError() throws Exception {
		String userId = insertUser(now().minusMinutes(1));
		insertResume(userId);
		try (Connection deletion = dataSource.getConnection()) {
			deletion.setAutoCommit(false);
			// What AccountDeletionService does: lock the row for update, then delete.
			try (PreparedStatement lock = deletion.prepareStatement("SELECT id FROM users WHERE id = ? FOR UPDATE")) {
				lock.setString(1, userId);
				lock.executeQuery().close();
			}
			Future<RetentionCleanupService.Report> run = other.submit(() -> cleanup("delete", "off", 100, 10).runOnce());
			Thread.sleep(1_500);
			assertThat(run.isDone()).as("the cleanup waits for the deletion's transaction").isFalse();
			try (PreparedStatement delete = deletion.prepareStatement("DELETE FROM users WHERE id = ?")) {
				delete.setString(1, userId);
				delete.executeUpdate();
			}
			deletion.commit();

			assertThat(run.get(60, TimeUnit.SECONDS)).isEqualTo(new RetentionCleanupService.Report(false, 0, 0,
					RetentionCleanupService.OwnerlessMode.OFF, 0, 0));
		}
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id = ?", userId)).isZero();
	}

	@Test
	void concurrentRunsDeleteEachAccountOnceBetweenThem() throws Exception {
		List<String> expired = new ArrayList<>();
		for (int i = 0; i < 12; i++) {
			String userId = insertUser(now().minusMinutes(30 - i));
			insertResume(userId);
			expired.add(userId);
		}

		Future<RetentionCleanupService.Report> first = other.submit(() -> cleanup("delete", "off", 3, 10).runOnce());
		Future<RetentionCleanupService.Report> second = other.submit(() -> cleanup("delete", "off", 3, 10).runOnce());
		RetentionCleanupService.Report a = first.get(120, TimeUnit.SECONDS);
		RetentionCleanupService.Report b = second.get(120, TimeUnit.SECONDS);
		// A lock conflict between the two is a failure retried on the next run,
		// never a double count or a half-deleted account.
		RetentionCleanupService.Report c = cleanup("delete", "off", 100, 10).runOnce();

		assertThat(a.accounts() + b.accounts() + c.accounts()).isEqualTo(12);
		assertThat(a.resumesOfAccounts() + b.resumesOfAccounts() + c.resumesOfAccounts()).isEqualTo(12);
		assertThat(c.failures()).isZero();
		assertThat(usersPresent(expired.toArray(String[]::new))).isEmpty();
		assertThat(count("SELECT COUNT(*) FROM resumes WHERE owner_id IN (" + placeholders(12) + ")",
				expired.toArray())).isZero();
	}

	// --- helpers ---

	private RetentionCleanupService cleanup(String mode, String ownerless, int batchSize, int maxBatches) {
		return new RetentionCleanupService(userRepository, resumeRepository, accountExpiryPolicy, expiredAccountService,
				transactionManager, mode, ownerless, batchSize, maxBatches);
	}

	private LocalDateTime now() {
		return LocalDateTime.now(ZoneOffset.UTC);
	}

	private String insertUser(LocalDateTime expiresAt) {
		String userId = UUID.randomUUID().toString();
		jdbcTemplate.update("INSERT INTO users (id, email, password_hash, expires_at) VALUES (?, ?, 'hash', ?)", userId,
				"retention-" + userId + "@example.test", expiresAt);
		return userId;
	}

	private String insertResume(String ownerId) {
		String resumeId = UUID.randomUUID().toString();
		jdbcTemplate.update("INSERT INTO resumes (id, original_filename, content_type, file_size_bytes, extracted_text, "
				+ "processing_status, owner_id) VALUES (?, 'sample.txt', 'text/plain', 10, 'Synthetic text', "
				+ "'COMPLETED', ?)", resumeId, ownerId);
		jdbcTemplate.update("INSERT INTO resume_profiles (id, resume_id, full_name, profile_status) "
				+ "VALUES (?, ?, 'Synthetic Person', 'COMPLETED')", UUID.randomUUID().toString(), resumeId);
		jdbcTemplate.update("INSERT INTO resume_skills (id, resume_id, skill_name) VALUES (?, ?, 'java')",
				UUID.randomUUID().toString(), resumeId);
		return resumeId;
	}

	private List<String> usersPresent(String... ids) {
		List<String> present = new ArrayList<>();
		for (String id : ids) {
			if (count("SELECT COUNT(*) FROM users WHERE id = ?", id) == 1) {
				present.add(id);
			}
		}
		return present;
	}

	private String snapshot() {
		return count("SELECT COUNT(*) FROM users") + "|" + count("SELECT COUNT(*) FROM resumes") + "|"
				+ count("SELECT COUNT(*) FROM resume_profiles") + "|" + count("SELECT COUNT(*) FROM resume_skills");
	}

	private static String placeholders(int n) {
		return String.join(", ", java.util.Collections.nCopies(n, "?"));
	}

	private int count(String sql, Object... args) {
		Integer value = jdbcTemplate.queryForObject(sql, Integer.class, args);
		return value == null ? 0 : value;
	}

}
