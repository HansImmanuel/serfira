package com.serfira;

import javax.sql.DataSource;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.springframework.boot.flyway.autoconfigure.FlywayConnectionDetails;
import org.springframework.boot.jdbc.autoconfigure.JdbcConnectionDetails;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.postgresql.PostgreSQLContainer;

import com.serfira.support.FixtureJdbc;
import com.serfira.support.TestDatabase;

/**
 * The shared test database. The application runs as the restricted {@code serfira_app} role, exactly as in a
 * deployment, and Flyway migrates as the container's owner role (see {@link TestDatabase}).
 *
 * <p>Suites get a second, owner-connected {@code JdbcTemplate} through {@link FixtureJdbc} for fixtures and
 * cleanup. Declaring it makes Spring Boot's own {@code JdbcTemplate} auto-configuration back off, so this class
 * declares the application's template itself, as the primary one, the same way that auto-configuration does.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestcontainersConfiguration {

	@Bean
	PostgreSQLContainer postgresContainer() {
		return TestDatabase.postgres();
	}

	/**
	 * The application's datasource logs in as the application role. Connection-details beans, not dynamic
	 * properties: a web-environment test starts Tomcat, and with it the datasource, before dynamic properties
	 * are registered.
	 */
	@Bean
	JdbcConnectionDetails applicationConnectionDetails(PostgreSQLContainer postgres) {
		return new JdbcConnectionDetails() {

			@Override
			public String getJdbcUrl() {
				return postgres.getJdbcUrl();
			}

			@Override
			public String getUsername() {
				return TestDatabase.APP_ROLE;
			}

			@Override
			public String getPassword() {
				return TestDatabase.APP_ROLE_PASSWORD;
			}
		};
	}

	/** Flyway migrates as the container's owner role. */
	@Bean
	FlywayConnectionDetails flywayConnectionDetails(PostgreSQLContainer postgres) {
		return new FlywayConnectionDetails() {

			@Override
			public String getJdbcUrl() {
				return postgres.getJdbcUrl();
			}

			@Override
			public String getUsername() {
				return postgres.getUsername();
			}

			@Override
			public String getPassword() {
				return postgres.getPassword();
			}
		};
	}

	/** The application's {@code JdbcTemplate}, on the application role's datasource. */
	@Bean
	@Primary
	JdbcTemplate jdbcTemplate(DataSource dataSource) {
		return new JdbcTemplate(dataSource);
	}

	/**
	 * A small owner-role pool for {@link #fixtureJdbcTemplate}. It is not a {@link DataSource} bean, which would
	 * make the application's datasource auto-configuration back off.
	 */
	@Bean(destroyMethod = "close")
	FixtureConnections fixtureConnections(PostgreSQLContainer postgres) {
		HikariConfig config = new HikariConfig();
		config.setJdbcUrl(postgres.getJdbcUrl());
		config.setUsername(postgres.getUsername());
		config.setPassword(postgres.getPassword());
		config.setMaximumPoolSize(4);
		config.setPoolName("test-fixture");
		return new FixtureConnections(new HikariDataSource(config));
	}

	@Bean
	@FixtureJdbc
	JdbcTemplate fixtureJdbcTemplate(FixtureConnections connections) {
		return new JdbcTemplate(connections.pool());
	}

	/** Holds the owner-role pool so the context closes it. */
	record FixtureConnections(HikariDataSource pool) implements AutoCloseable {

		@Override
		public void close() {
			pool.close();
		}
	}
}
