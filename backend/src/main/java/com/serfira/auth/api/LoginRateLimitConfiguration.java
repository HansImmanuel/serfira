package com.serfira.auth.api;

import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterProperties;
import org.springframework.boot.web.servlet.FilterRegistrationBean;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import com.serfira.auth.application.LoginRateLimiter;
import tools.jackson.databind.ObjectMapper;

/**
 * Registers {@link LoginRateLimitFilter} (task T47) after the correlation-id filter, so a 429 still carries
 * its correlation id, and ahead of the Spring Security chain, so a refused request costs no authentication
 * work. A registration bean rather than a bare filter bean for the same reason as
 * {@code ObservabilityConfiguration}: MockMvc honors the explicit order.
 */
@Configuration
public class LoginRateLimitConfiguration {

	@Bean
	FilterRegistrationBean<LoginRateLimitFilter> loginRateLimitFilter(LoginRateLimiter limiter,
			ObjectMapper objectMapper) {
		FilterRegistrationBean<LoginRateLimitFilter> registration =
				new FilterRegistrationBean<>(new LoginRateLimitFilter(limiter, objectMapper));
		registration.setOrder(SecurityFilterProperties.DEFAULT_FILTER_ORDER - 5);
		return registration;
	}
}
