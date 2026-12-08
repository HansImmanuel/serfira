package com.serfira.shared.job.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.type.filter.AnnotationTypeFilter;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.util.ClassUtils;

/**
 * Every {@code @Scheduled} job runs on one shared pool. A nightly job can run for many minutes, and the nightly
 * jobs can overlap, so the pool keeps one thread per job: otherwise the overlapping nightly jobs can take every
 * thread and the five-second outbox publisher waits until one of them finishes.
 */
class JobSchedulingConfigurationTest {

	@Test
	void theSchedulingPoolHasOneThreadForEveryScheduledJob() {
		ClassPathScanningCandidateComponentProvider scanner = new ClassPathScanningCandidateComponentProvider(false);
		scanner.addIncludeFilter(new AnnotationTypeFilter(Component.class));

		long scheduledMethods = scanner.findCandidateComponents("com.serfira").stream()
				.map(BeanDefinition::getBeanClassName)
				.map(name -> ClassUtils.resolveClassName(name, getClass().getClassLoader()))
				.flatMap(type -> Arrays.stream(type.getDeclaredMethods()))
				.filter(method -> AnnotatedElementUtils.hasAnnotation(method, Scheduled.class))
				.count();

		assertThat(scheduledMethods).as("@Scheduled methods on components").isGreaterThan(0);
		assertThat(JobSchedulingConfiguration.SCHEDULING_POOL_SIZE).isGreaterThanOrEqualTo((int) scheduledMethods);
	}
}
