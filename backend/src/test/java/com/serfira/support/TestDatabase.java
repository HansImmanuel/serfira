package com.serfira.support;

import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The test database, set up the way a deployment is: the application connects as the restricted
 * {@code serfira_app} role, and Flyway migrates as the container's owner role (a superuser).
 *
 * <p>The container's init script creates {@code serfira_app} with a login before the first migration; the
 * migrations then grant it row access only. Test fixtures that need more than the application may do (TRUNCATE,
 * {@code session_replication_role}) use the owner connection: see {@link FixtureJdbc}.
 */
public final class TestDatabase {

	public static final String APP_ROLE = "serfira_app";
	public static final String APP_ROLE_PASSWORD = "serfira_app_test";

	private TestDatabase() {
	}

	/** A PostgreSQL 16 container whose init script creates the application role. */
	public static PostgreSQLContainer postgres() {
		return new PostgreSQLContainer(DockerImageName.parse("postgres:16"))
				.withInitScript("db/test-app-role.sql");
	}

	/**
	 * Spring properties for a context started by hand on {@code postgres}: the datasource logs in as the
	 * application role, Flyway as the owner role.
	 */
	public static String[] springProperties(PostgreSQLContainer postgres) {
		return new String[] {
				"spring.datasource.url=" + postgres.getJdbcUrl(),
				"spring.datasource.username=" + APP_ROLE,
				"spring.datasource.password=" + APP_ROLE_PASSWORD,
				"spring.flyway.user=" + postgres.getUsername(),
				"spring.flyway.password=" + postgres.getPassword()};
	}
}
