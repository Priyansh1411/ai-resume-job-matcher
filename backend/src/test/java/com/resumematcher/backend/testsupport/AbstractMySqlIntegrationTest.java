package com.resumematcher.backend.testsupport;

import java.util.Map;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.mysql.MySQLContainer;
import org.testcontainers.utility.DockerImageName;

public abstract class AbstractMySqlIntegrationTest {

	static final MySQLContainer MYSQL_CONTAINER =
			new MySQLContainer(DockerImageName.parse("mysql:8.4"))
					.withDatabaseName("resume_matcher_test")
					.withUsername("test")
					.withPassword("test");

	static {
		MYSQL_CONTAINER.start();
	}

	/**
	 * The shared container's connection settings, for tests that start the
	 * application themselves (e.g. two instances at once) instead of through
	 * a Spring test context.
	 */
	protected static Map<String, Object> datasourceProperties() {
		return Map.of(
				"spring.datasource.url", MYSQL_CONTAINER.getJdbcUrl(),
				"spring.datasource.username", MYSQL_CONTAINER.getUsername(),
				"spring.datasource.password", MYSQL_CONTAINER.getPassword());
	}

	/**
	 * A JDBC URL for another database on the same server, plus the root
	 * credentials needed to create it (the regular test user can only reach its
	 * own database).
	 */
	protected static String jdbcUrlForDatabase(String databaseName) {
		return MYSQL_CONTAINER.getJdbcUrl().replace("/" + MYSQL_CONTAINER.getDatabaseName(), "/" + databaseName);
	}

	protected static String rootJdbcUrl() {
		return jdbcUrlForDatabase("mysql");
	}

	protected static final String ROOT_USER = "root";

	protected static String rootPassword() {
		return MYSQL_CONTAINER.getPassword();
	}

	@DynamicPropertySource
	static void registerDatasourceProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", MYSQL_CONTAINER::getJdbcUrl);
		registry.add("spring.datasource.username", MYSQL_CONTAINER::getUsername);
		registry.add("spring.datasource.password", MYSQL_CONTAINER::getPassword);
	}

}
