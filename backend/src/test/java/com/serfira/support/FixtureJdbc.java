package com.serfira.support;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.beans.factory.annotation.Qualifier;

/**
 * Selects the test-fixture {@code JdbcTemplate}, which connects as the database owner instead of the
 * application role. Suites use it to seed and inspect rows and to reset tables between tests: TRUNCATE and
 * {@code session_replication_role} are exactly what the application role is not allowed to do.
 *
 * <p>Application beans never see it: the application's own {@code JdbcTemplate} is the primary one.
 */
@Target({ElementType.FIELD, ElementType.PARAMETER, ElementType.METHOD})
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Qualifier
public @interface FixtureJdbc {
}
