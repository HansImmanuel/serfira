package com.serfira.shared.audit;

import com.serfira.shared.clock.Clock;
import com.serfira.shared.clock.SystemClock;

import java.time.OffsetDateTime;
import java.util.UUID;

/**
 * Static bridge between JPA lifecycle callbacks and the Spring beans ({@code Clock}, {@code AuditContext}).
 *
 * <p>Hibernate instantiates JPA listeners itself, so Spring beans cannot be injected into {@link Auditable}
 * callbacks directly. Instead the beans are bound once at startup by
 * {@link AuditConfiguration#auditContext(Clock)}. The bridge stays internal to the audit package; the default
 * clock is a {@link SystemClock} so entities remain writable even before the context is configured.
 *
 * <p>Known trade-off (documented in the Sprint 0 code review): the static binding is JVM-global while
 * Spring test contexts are cached per configuration, so a newly refreshed context rebinds the static for
 * every already-cached context. Audit timestamps matter to the reports, which count penalties by
 * {@code created_at}, so a {@code TestExecutionListener} binds the running test's own context before each test.
 * The application itself has one context, so its binding never changes.
 */
public final class AuditSupport {

	private static final Clock FALLBACK_CLOCK = new SystemClock();

	private static volatile Clock clock = FALLBACK_CLOCK;
	private static volatile AuditContext auditContext;

	private AuditSupport() {
		// static holder only
	}

	/** Binds the application clock/audit context for all audit callbacks. Idempotent. */
	public static synchronized void configure(Clock clock, AuditContext auditContext) {
		AuditSupport.clock = clock == null ? FALLBACK_CLOCK : clock;
		AuditSupport.auditContext = auditContext;
	}

	/** Restores defaults (used between tests). */
	public static synchronized void reset() {
		AuditSupport.clock = FALLBACK_CLOCK;
		AuditSupport.auditContext = null;
	}

	static void onCreate(Auditable entity) {
		OffsetDateTime now = clock.now();
		UUID actor = currentActor();
		if (entity.createdAt == null) {
			entity.createdAt = now;
		}
		if (entity.createdBy == null) {
			entity.createdBy = actor;
		}
		entity.updatedAt = now;
		if (entity.updatedBy == null) {
			entity.updatedBy = actor;
		}
	}

	static void onUpdate(Auditable entity) {
		entity.updatedAt = clock.now();
		entity.updatedBy = currentActor();
	}

	/**
	 * Fills the creation audit fields of an append-only row. There is intentionally no update path:
	 * the table blocks UPDATE at the database level, so a posted row records only who created it and when.
	 */
	static void onCreate(ImmutableAuditable entity) {
		if (entity.createdAt == null) {
			entity.createdAt = clock.now();
		}
		if (entity.createdBy == null) {
			entity.createdBy = currentActor();
		}
	}

	private static UUID currentActor() {
		return auditContext == null ? AuditContext.SYSTEM_USER_ID : auditContext.actorId();
	}
}