package com.serfira.shared.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.Ordered;

import jakarta.servlet.DispatcherType;
import tools.jackson.databind.ObjectMapper;

/**
 * Registers {@link RequestBodyLimitFilter} right after the correlation-id filter (which runs first), so an
 * oversized declared body is refused before any other filter, the security chain or a message converter
 * reads it, and the refusal still carries a {@code request_id} (T44).
 */
@Configuration
public class RequestBoundsConfiguration {

	/** Runs immediately after {@code CorrelationIdFilter} ({@link Ordered#HIGHEST_PRECEDENCE}). */
	public static final int BODY_LIMIT_FILTER_ORDER = Ordered.HIGHEST_PRECEDENCE + 1;

	@Bean
	FilterRegistrationBean<RequestBodyLimitFilter> requestBodyLimitFilter(
			@Value("${serfira.http.max-request-body-bytes:65536}") long maxBytes, ObjectMapper objectMapper) {
		FilterRegistrationBean<RequestBodyLimitFilter> registration =
				new FilterRegistrationBean<>(new RequestBodyLimitFilter(maxBytes, objectMapper));
		registration.setOrder(BODY_LIMIT_FILTER_ORDER);
		registration.setDispatcherTypes(DispatcherType.REQUEST);
		return registration;
	}
}
