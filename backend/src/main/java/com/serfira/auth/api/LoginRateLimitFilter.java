package com.serfira.auth.api;

import java.io.IOException;
import java.util.Set;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.filter.OncePerRequestFilter;

import com.serfira.auth.application.LoginRateLimiter;
import com.serfira.shared.api.ApiResponse;
import com.serfira.shared.error.ApiError;
import com.serfira.shared.error.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.ObjectMapper;

/**
 * Applies {@link LoginRateLimiter} to the anonymous auth endpoints before Spring Security and before the
 * body is read (task T47). The source is {@link HttpServletRequest#getRemoteAddr()}: the socket peer unless
 * the deployment opts into a trusted proxy with {@code server.forward-headers-strategy}, so a client cannot
 * pick its own source by sending {@code X-Forwarded-For}.
 */
public class LoginRateLimitFilter extends OncePerRequestFilter {

	static final Set<String> LIMITED_PATHS = Set.of("/api/v1/auth/login", "/api/v1/auth/refresh",
			"/api/v1/auth/logout");

	private final LoginRateLimiter limiter;
	private final ObjectMapper objectMapper;

	public LoginRateLimitFilter(LoginRateLimiter limiter, ObjectMapper objectMapper) {
		this.limiter = limiter;
		this.objectMapper = objectMapper;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !"POST".equals(request.getMethod()) || !LIMITED_PATHS.contains(request.getRequestURI());
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		LoginRateLimiter.Decision decision = limiter.tryAcquire(request.getRemoteAddr());
		if (decision.allowed()) {
			chain.doFilter(request, response);
			return;
		}
		response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
		response.setHeader(HttpHeaders.RETRY_AFTER, Long.toString(decision.retryAfterSeconds()));
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		objectMapper.writeValue(response.getWriter(), ApiResponse.fail(ApiError.of(ErrorCode.RATE_LIMITED,
				"Too many authentication requests; try again in " + decision.retryAfterSeconds() + " second(s)")));
	}
}
