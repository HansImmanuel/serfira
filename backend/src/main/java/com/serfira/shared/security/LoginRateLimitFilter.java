package com.serfira.shared.security;

import java.io.IOException;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import com.serfira.shared.api.ApiResponse;
import com.serfira.shared.error.ApiError;
import com.serfira.shared.error.ErrorCode;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.ObjectMapper;

/**
 * Applies {@link LoginRateLimiter} to the anonymous token endpoints (task T47, ADR-023 D8 addendum).
 *
 * <p>Login and refresh are counted in separate windows per source, so failed logins from a shared address
 * (an office NAT) cannot block the token rotation of operators already signed in. Logout is not limited at
 * all: it costs one hash lookup, and refusing it would leave a refresh token the client has already
 * forgotten valid on the server.
 *
 * <p>It runs <b>inside</b> the security chain, right after the {@code CorsFilter}
 * ({@code ResourceServerSecurityConfiguration}), so a 429 carries the CORS headers a browser needs to read it,
 * and before authentication and before the body is read. The paths are matched with the same decoded-path
 * matcher the authorization rules use, so a percent-encoded spelling of {@code /login} that MVC would still route
 * to the login handler spends the same budget.
 *
 * <p>The key is {@link ClientSource#of} the remote address: the socket peer unless the deployment opts into a
 * trusted proxy, so a client cannot pick its own source by sending {@code X-Forwarded-For}. Not a bean on
 * purpose: a {@code Filter} bean would also be registered with the servlet container and run twice.
 */
public class LoginRateLimitFilter extends OncePerRequestFilter {

	static final RequestMatcher LOGIN =
			PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/v1/auth/login");
	static final RequestMatcher REFRESH =
			PathPatternRequestMatcher.withDefaults().matcher(HttpMethod.POST, "/api/v1/auth/refresh");
	static final RequestMatcher LIMITED = new OrRequestMatcher(LOGIN, REFRESH);

	private final LoginRateLimiter limiter;
	private final ObjectMapper objectMapper;

	public LoginRateLimitFilter(LoginRateLimiter limiter, ObjectMapper objectMapper) {
		this.limiter = limiter;
		this.objectMapper = objectMapper;
	}

	@Override
	protected boolean shouldNotFilter(HttpServletRequest request) {
		return !LIMITED.matches(request);
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		String window = LOGIN.matches(request) ? "login " : "refresh ";
		LoginRateLimiter.Decision decision = limiter.tryAcquire(window + ClientSource.of(request.getRemoteAddr()));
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
