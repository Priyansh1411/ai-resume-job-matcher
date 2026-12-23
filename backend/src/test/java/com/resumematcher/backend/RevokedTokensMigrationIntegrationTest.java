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
 * The V6 migration is purely additive on a database that already holds data
 * under the previous (V1-V5) schema - the upgrade path of every existing
 * deployment - not just on the fresh database every other test starts from.
 * Runs Flyway directly against a scratch database on the shared container,
 * created and dropped by this test.
 */
class RevokedTokensMigrationIntegrationTest extends AbstractMySqlIntegrationTest {

	@Test
	void upgradingFromTheV5SchemaKeepsExistingDataAndAddsTheRevocationTable() throws Exception {
		String database = "migration_check_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
		try (Connection root = DriverManager.getConnection(rootJdbcUrl(), ROOT_USER, rootPassword());
				Statement statement = root.createStatement()) {
			statement.execute("CREATE DATABASE " + database);
		}
		String url = jdbcUrlForDatabase(database);
		try {
			flyway(url, "5").migrate();
			try (Connection connection = DriverManager.getConnection(url, ROOT_USER, rootPassword());
					Statement statement = connection.createStatement()) {
				statement.execute("INSERT INTO users (id, email, password_hash) VALUES "
						+ "('11111111-1111-1111-1111-111111111111', 'existing@example.test', 'hash')");
				statement.execute("INSERT INTO resumes (id, original_filename, content_type, file_size_bytes, "
						+ "extracted_text, processing_status, owner_id) VALUES ('22222222-2222-2222-2222-222222222222', "
						+ "'cv.pdf', 'application/pdf', 1234, 'Synthetic text', 'COMPLETED', "
						+ "'11111111-1111-1111-1111-111111111111')");
				statement.execute("INSERT INTO resume_skills (id, resume_id, skill_name) VALUES "
						+ "('33333333-3333-3333-3333-333333333333', '22222222-2222-2222-2222-222222222222', 'java')");
			}

			var result = flyway(url, null).migrate();

			assertThat(result.success).isTrue();
			assertThat(result.migrations).extracting(migration -> migration.version).contains("6");
			try (Connection connection = DriverManager.getConnection(url, ROOT_USER, rootPassword());
					Statement statement = connection.createStatement()) {
				assertThat(single(statement, "SELECT COUNT(*) FROM users")).isEqualTo("1");
				assertThat(single(statement, "SELECT original_filename FROM resumes")).isEqualTo("cv.pdf");
				assertThat(single(statement, "SELECT skill_name FROM resume_skills")).isEqualTo("java");
				assertThat(single(statement, "SELECT COUNT(*) FROM revoked_tokens")).isEqualTo("0");
				assertThat(column(statement, "SELECT COLUMN_NAME FROM information_schema.KEY_COLUMN_USAGE "
						+ "WHERE TABLE_SCHEMA = '" + database + "' AND TABLE_NAME = 'revoked_tokens' "
						+ "AND CONSTRAINT_NAME = 'PRIMARY' ORDER BY ORDINAL_POSITION"))
						.containsExactly("issuer", "token_id");
				assertThat(column(statement, "SELECT DISTINCT INDEX_NAME FROM information_schema.STATISTICS "
						+ "WHERE TABLE_SCHEMA = '" + database + "' AND TABLE_NAME = 'revoked_tokens'"))
						.contains("idx_revoked_tokens_expires_at");
			}
			// Re-running is a no-op: nothing left to apply.
			assertThat(flyway(url, null).migrate().migrationsExecuted).isZero();
		} finally {
			try (Connection root = DriverManager.getConnection(rootJdbcUrl(), ROOT_USER, rootPassword());
					Statement statement = root.createStatement()) {
				statement.execute("DROP DATABASE IF EXISTS " + database);
			}
		}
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
