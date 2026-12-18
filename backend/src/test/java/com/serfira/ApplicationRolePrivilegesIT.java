package com.serfira;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.sql.SQLException;
import java.util.List;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;

import com.serfira.support.FixtureJdbc;
import com.serfira.support.TestDatabase;

/**
 * The application connects as {@code serfira_app}, a role that cannot switch off the database guarantees: it
 * owns no table, holds no TRUNCATE or TRIGGER privilege, and cannot make its session skip triggers. Flyway
 * migrated the schema as a different, privileged role. Every statement below that must fail runs on the
 * application's own connection pool.
 */
@Import(TestcontainersConfiguration.class)
@SpringBootTest
class ApplicationRolePrivilegesIT {

	@Autowired
	JdbcTemplate applicationJdbc;

	@Autowired
	@FixtureJdbc
	JdbcTemplate ownerJdbc;

	@Test
	void theApplicationConnectsAsTheApplicationRole() {
		assertThat(applicationJdbc.queryForObject("select current_user", String.class))
				.isEqualTo(TestDatabase.APP_ROLE);
	}

	@Test
	void theApplicationRoleIsNeitherSuperuserNorAbleToCreateRoles() {
		assertThat(ownerJdbc.queryForObject(
				"select rolsuper or rolcreaterole or rolcreatedb or rolbypassrls from pg_roles where rolname = ?",
				Boolean.class, TestDatabase.APP_ROLE)).isFalse();
	}

	@Test
	void flywayMigratedAsAnotherRole() {
		List<String> installers = ownerJdbc.queryForList(
				"select distinct installed_by from flyway_schema_history", String.class);

		assertThat(installers).isNotEmpty().doesNotContain(TestDatabase.APP_ROLE);
	}

	@Test
	void theApplicationRoleOwnsNoTableAndHoldsNoTruncateOrTriggerPrivilege() {
		List<String> applicationTables = ownerJdbc.queryForList("""
				select tablename from pg_tables
				 where schemaname = 'public' and tablename <> 'flyway_schema_history'
				""", String.class);
		assertThat(applicationTables).contains("journal_line", "system_parameter", "payment");

		assertThat(ownerJdbc.queryForList(
				"select tablename from pg_tables where tableowner = ?", String.class, TestDatabase.APP_ROLE))
				.isEmpty();
		assertThat(ownerJdbc.queryForList("""
				select tablename from pg_tables
				 where schemaname = 'public'
				   and (has_table_privilege(?, format('%I.%I', schemaname, tablename), 'TRUNCATE')
				        or has_table_privilege(?, format('%I.%I', schemaname, tablename), 'TRIGGER'))
				""", String.class, TestDatabase.APP_ROLE, TestDatabase.APP_ROLE))
				.isEmpty();
	}

	@Test
	void theApplicationRoleReadsAndWritesEveryApplicationTable() {
		assertThat(ownerJdbc.queryForList("""
				select tablename from pg_tables
				 where schemaname = 'public' and tablename <> 'flyway_schema_history'
				   and not (has_table_privilege(?, format('%I.%I', schemaname, tablename), 'SELECT')
				            and has_table_privilege(?, format('%I.%I', schemaname, tablename), 'INSERT')
				            and has_table_privilege(?, format('%I.%I', schemaname, tablename), 'UPDATE')
				            and has_table_privilege(?, format('%I.%I', schemaname, tablename), 'DELETE'))
				""", String.class, TestDatabase.APP_ROLE, TestDatabase.APP_ROLE, TestDatabase.APP_ROLE,
				TestDatabase.APP_ROLE))
				.isEmpty();
	}

	@Test
	void theApplicationCannotTruncateAGuardedTable() {
		assertInsufficientPrivilege(() -> applicationJdbc.execute("truncate table journal_line"));
	}

	@Test
	void theApplicationCannotDisableATrigger() {
		assertInsufficientPrivilege(() -> applicationJdbc.execute("alter table system_parameter disable trigger all"));
	}

	@Test
	void theApplicationCannotMakeItsSessionSkipTriggers() {
		assertInsufficientPrivilege(() -> applicationJdbc.execute("set session_replication_role = replica"));
	}

	@Test
	void theApplicationCannotReadOrRewriteTheMigrationHistory() {
		assertInsufficientPrivilege(() -> applicationJdbc.queryForObject(
				"select count(*) from flyway_schema_history", Long.class));
	}

	/**
	 * PostgreSQL answers every one of these refusals, "permission denied" and "must be owner" alike, with SQLSTATE
	 * 42501 (insufficient_privilege).
	 */
	private static void assertInsufficientPrivilege(ThrowingCallable statement) {
		assertThatThrownBy(statement)
				.isInstanceOf(DataAccessException.class)
				.rootCause()
				.isInstanceOfSatisfying(SQLException.class,
						cause -> assertThat(cause.getSQLState()).isEqualTo("42501"));
	}
}
