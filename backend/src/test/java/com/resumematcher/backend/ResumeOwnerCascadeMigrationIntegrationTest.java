package com.resumematcher.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;

/**
 * V7 swaps the resumes-to-users foreign key from ON DELETE SET NULL (V5) to ON
 * DELETE CASCADE. Checked on a database that already holds data under the V6
 * schema, the upgrade path of every existing deployment, including a resume
 * with no owner, which V5 allowed and V7 must leave untouched.
 */
class ResumeOwnerCascadeMigrationIntegrationTest extends AbstractMySqlIntegrationTest {

	private static final String USER_A = "aaaaaaaa-0000-0000-0000-000000000001";
	private static final String USER_B = "bbbbbbbb-0000-0000-0000-000000000002";
	private static final String RESUME_A = "aaaaaaaa-1111-1111-1111-000000000001";
	private static final String RESUME_B = "bbbbbbbb-1111-1111-1111-000000000002";
	private static final String RESUME_ORPHAN = "cccccccc-1111-1111-1111-000000000003";

	@Test
	void upgradingFromV6KeepsEveryRowAndMakesDeletingAUserDeleteItsResumes() throws Exception {
		String database = "migration_check_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
		try (Connection root = DriverManager.getConnection(rootJdbcUrl(), ROOT_USER, rootPassword());
				Statement statement = root.createStatement()) {
			statement.execute("CREATE DATABASE " + database);
		}
		String url = jdbcUrlForDatabase(database);
		try {
			flyway(url, "6").migrate();
			try (Connection connection = DriverManager.getConnection(url, ROOT_USER, rootPassword());
					Statement statement = connection.createStatement()) {
				statement.execute("INSERT INTO users (id, email, password_hash) VALUES "
						+ "('" + USER_A + "', 'a@example.test', 'hash'), ('" + USER_B + "', 'b@example.test', 'hash')");
				insertResume(statement, RESUME_A, "'" + USER_A + "'");
				insertResume(statement, RESUME_B, "'" + USER_B + "'");
				// Ownerless, as a resume uploaded before V5, or one left behind by a
				// users row deleted by hand under V5's SET NULL, would be.
				insertResume(statement, RESUME_ORPHAN, "NULL");
			}

			// Up to V7 only: this test is about V7 (V8 has its own,
			// AccountExpiryMigrationIntegrationTest).
			var result = flyway(url, "7").migrate();

			assertThat(result.success).isTrue();
			assertThat(result.migrations).extracting(migration -> migration.version).containsExactly("7");
			try (Connection connection = DriverManager.getConnection(url, ROOT_USER, rootPassword());
					Statement statement = connection.createStatement()) {
				// Nothing changed or deleted by the migration itself.
				assertThat(single(statement, "SELECT COUNT(*) FROM users")).isEqualTo("2");
				assertThat(single(statement, "SELECT COUNT(*) FROM resumes")).isEqualTo("3");
				assertThat(single(statement, "SELECT COUNT(*) FROM resume_profiles")).isEqualTo("3");
				assertThat(single(statement, "SELECT COUNT(*) FROM resume_skills")).isEqualTo("3");
				assertThat(single(statement, "SELECT COUNT(*) FROM resumes WHERE owner_id IS NULL")).isEqualTo("1");

				// Exactly one foreign key from resumes to users, the new one, cascading.
				assertThat(column(statement, "SELECT CONCAT(CONSTRAINT_NAME, ' ', DELETE_RULE) "
						+ "FROM information_schema.REFERENTIAL_CONSTRAINTS WHERE CONSTRAINT_SCHEMA = '" + database
						+ "' AND TABLE_NAME = 'resumes' AND REFERENCED_TABLE_NAME = 'users'"))
						.containsExactly("fk_resumes_owner_cascade CASCADE");

				// Deleting a users row by any route now deletes its resumes, and through
				// V2 and V3 their profiles and skills. Nobody else's rows are touched.
				statement.execute("DELETE FROM users WHERE id = '" + USER_A + "'");
				assertThat(column(statement, "SELECT id FROM resumes ORDER BY id"))
						.containsExactly(RESUME_B, RESUME_ORPHAN);
				assertThat(column(statement, "SELECT resume_id FROM resume_profiles ORDER BY resume_id"))
						.containsExactly(RESUME_B, RESUME_ORPHAN);
				assertThat(column(statement, "SELECT resume_id FROM resume_skills ORDER BY resume_id"))
						.containsExactly(RESUME_B, RESUME_ORPHAN);
			}
			// Re-running is a no-op: nothing left to apply.
			assertThat(flyway(url, "7").migrate().migrationsExecuted).isZero();
		} finally {
			try (Connection root = DriverManager.getConnection(rootJdbcUrl(), ROOT_USER, rootPassword());
					Statement statement = root.createStatement()) {
				statement.execute("DROP DATABASE IF EXISTS " + database);
			}
		}
	}

	private static void insertResume(Statement statement, String resumeId, String ownerSql) throws Exception {
		statement.execute("INSERT INTO resumes (id, original_filename, content_type, file_size_bytes, "
				+ "extracted_text, processing_status, owner_id) VALUES ('" + resumeId + "', 'cv.pdf', "
				+ "'application/pdf', 1234, 'Synthetic text', 'COMPLETED', " + ownerSql + ")");
		statement.execute("INSERT INTO resume_profiles (id, resume_id, full_name, profile_status) VALUES ('"
				+ UUID.randomUUID() + "', '" + resumeId + "', 'Synthetic Person', 'COMPLETED')");
		statement.execute("INSERT INTO resume_skills (id, resume_id, skill_name) VALUES ('"
				+ UUID.randomUUID() + "', '" + resumeId + "', 'java')");
	}

	private static Flyway flyway(String url, String target) {
		var configuration = Flyway.configure()
				.dataSource(url, ROOT_USER, rootPassword())
				.locations("classpath:db/migration");
		if (target != null) {
			configuration.target(target);
		}
		return configuration.load();
	}

	private static String single(Statement statement, String sql) throws Exception {
		try (ResultSet resultSet = statement.executeQuery(sql)) {
			resultSet.next();
			return resultSet.getString(1);
		}
	}

	private static List<String> column(Statement statement, String sql) throws Exception {
		List<String> values = new ArrayList<>();
		try (ResultSet resultSet = statement.executeQuery(sql)) {
			while (resultSet.next()) {
				values.add(resultSet.getString(1));
			}
		}
		return values;
	}

}
