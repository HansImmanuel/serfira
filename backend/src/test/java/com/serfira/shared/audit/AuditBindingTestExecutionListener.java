package com.serfira.shared.audit;

import com.serfira.shared.clock.Clock;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.support.AbstractTestExecutionListener;
import org.springframework.test.context.support.DependencyInjectionTestExecutionListener;

/**
 * Binds the audit callbacks to the clock and audit context of the application context the test runs in.
 *
 * <p>{@link AuditSupport} is JVM-global and is bound when a context starts, while test contexts are cached and
 * reused. Without this listener a test that returns to a cached context gets {@code created_at} from the clock
 * of whichever context started last. Reports count penalties by {@code created_at}, so their figures would
 * depend on the order in which the test classes run. Registered for every test in {@code META-INF/spring.factories}.
 */
public class AuditBindingTestExecutionListener extends AbstractTestExecutionListener {

	/** After dependency injection, which has loaded the context, and before any {@code @BeforeEach}. */
	@Override
	public int getOrder() {
		return DependencyInjectionTestExecutionListener.ORDER + 1;
	}

	@Override
	public void beforeTestMethod(TestContext testContext) {
		if (!testContext.hasApplicationContext()) {
			return;
		}
		ApplicationContext context = testContext.getApplicationContext();
		AuditContext auditContext = context.getBeanProvider(AuditContext.class).getIfUnique();
		Clock clock = context.getBeanProvider(Clock.class).getIfUnique();
		if (auditContext != null && clock != null) {
			AuditSupport.configure(clock, auditContext);
		}
	}
}
