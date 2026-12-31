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
 * V8 adds {@code users.expires_at} and its index. Checked on a database that
 * already holds data under the V7 schema - the upgrade path of every existing
 * deployment - including a resume without an owner: no row changes, and no
 * existing account is given an expiry, so none can ever be deleted by the
 * retention cleanup.
 */
class AccountExpiryMigrationIntegrationTest extends AbstractMySqlIntegrationTest {

	private static final String USER_A = "aaaaaaaa-0000-0000-0000-000000000001";
	private static final String USER_B = "bbbbbbbb-0000-0000-0000-000000000002";

	@Test
	void upgradingFromV7ChangesNoRowAndLeavesEveryExistingAccountWithoutExpiry() throws Exception {
		String database = "migration_check_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
		try (Connection root = DriverManager.getConnection(rootJdbcUrl(), ROOT_USER, rootPassword());
				Statement statement = root.createStatement()) {
			statement.execute("CREATE DATABASE " + database);
		}
		String url = jdbcUrlForDatabase(database);
		try {
			flyway(url, "7").migrate();
			String before;
			try (Connection connection = DriverManager.getConnection(url, ROOT_USER, rootPassword());
					Statement statement = connection.createStatement()) {
				statement.execute("INSERT INTO users (id, email, password_hash) VALUES "
						+ "('" + USER_A + "', 'a@example.test', 'hash-a'), ('" + USER_B + "', 'b@example.test', 'hash-b')");
				insertResume(statement, "aaaaaaaa-1111-1111-1111-000000000001", "'" + USER_A + "'");
				insertResume(statement, "bbbbbbbb-1111-1111-1111-000000000002", "'" + USER_B + "'");
				insertResume(statement, "cccccccc-1111-1111-1111-000000000003", "NULL");
				before = snapshot(statement);
			}

			var result = flyway(url, null).migrate();

			assertThat(result.success).isTrue();
			assertThat(result.migrations).extracting(migration -> migration.version).containsExactly("8");
			try (Connection connection = DriverManager.getConnection(url, ROOT_USER, rootPassword());
					Statement statement = connection.createStatement()) {
				// Every pre-existing value is unchanged, timestamps included.
				assertThat(snapshot(statement)).isEqualTo(before);
				assertThat(single(statement, "SELECT COUNT(*) FROM users WHERE expires_at IS NOT NULL")).isEqualTo("0");
				assertThat(column(statement, "SELECT CONCAT(COLUMN_NAME, ' ', COLUMN_TYPE, ' ', IS_NULLABLE) "
						+ "FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = '" + database
						+ "' AND TABLE_NAME = 'users' AND COLUMN_NAME = 'expires_at'"))
						.containsExactly("expires_at datetime(6) YES");
				assertThat(column(statement, "SELECT DISTINCT INDEX_NAME FROM information_schema.STATISTICS "
						+ "WHERE TABLE_SCHEMA = '" + database + "' AND TABLE_NAME = 'users' AND COLUMN_NAME = 'expires_at'"))
						.containsExactly("idx_users_expires_at");
				// What the retention cleanup selects: nothing that existed before.
				assertThat(single(statement, "SELECT COUNT(*) FROM users WHERE expires_at <= '9999-12-31'")).isEqualTo("0");
			}
			assertThat(flyway(url, null).migrate().migrationsExecuted).isZero();
		} finally {
			try (Connection root = DriverManager.getConnection(rootJdbcUrl(), ROOT_USER, rootPassword());
					Statement statement = root.createStatement()) {
				statement.execute("DROP DATABASE IF EXISTS " + database);
			}
		}
	}

	private static String snapshot(Statement statement) throws Exception {
		return String.join("\n", column(statement,
				"SELECT CONCAT_WS('|', id, email, password_hash, created_at, updated_at) FROM users ORDER BY id"))
				+ "\n" + String.join("\n", column(statement,
				"SELECT CONCAT_WS('|', id, IFNULL(owner_id, '-'), original_filename, extracted_text, processing_status, "
						+ "created_at) FROM resumes ORDER BY id"))
				+ "\n" + single(statement, "SELECT COUNT(*) FROM resume_profiles")
				+ "|" + single(statement, "SELECT COUNT(*) FROM resume_skills");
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
