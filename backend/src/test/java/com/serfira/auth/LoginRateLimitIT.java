package com.serfira.auth;

import java.net.URI;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.serfira.TestcontainersConfiguration;
import com.serfira.shared.clock.FixedClock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Per-source rate limit on the anonymous auth endpoints (task T47, ADR-023 D8 addendum): a fixed one-minute
 * window per client address on {@code POST /api/v1/auth/login} and, in a window of its own, on
 * {@code /refresh}, answered before the body is read. Logout is never limited, so it can always revoke. It bounds what one source can spend on Argon2 verifications, including for usernames that do not
 * exist (which never reach the per-account lockout).
 *
 * <p>The shared test configuration sets the limit high so the other auth ITs are not throttled; this class
 * runs in its own context with the production value of 20. Each test uses its own source addresses, so the
 * limiter's state carried between tests never matters.
 */
@Import({TestcontainersConfiguration.class, AuthClockTestConfiguration.class})
@SpringBootTest(properties = "serfira.auth.rate-limit.requests-per-minute=20")
@AutoConfigureMockMvc
class LoginRateLimitIT {

	private static final int LIMIT = 20;
	private static final String BROWSER_ORIGIN = "http://localhost:3000";

	@Autowired
	MockMvc mockMvc;

	@Autowired
	ObjectMapper objectMapper;

	@Autowired
	FixedClock authFixedClock;

	@BeforeEach
	void pinTheClock() {
		authFixedClock.set(OffsetDateTime.now(ZoneOffset.ofHours(7)).truncatedTo(ChronoUnit.SECONDS));
	}

	@Test
	void theTwentyFirstLoginFromOneSourceInAMinuteIsRateLimitedEvenForUnknownUsernames() throws Exception {
		for (int attempt = 1; attempt <= LIMIT; attempt++) {
			assertThat(login("10.1.0.1").getResponse().getStatus()).as("attempt %d", attempt).isEqualTo(401);
		}

		MvcResult limited = login("10.1.0.1");

		assertThat(limited.getResponse().getStatus()).isEqualTo(429);
		JsonNode body = objectMapper.readTree(limited.getResponse().getContentAsString());
		assertThat(body.get("data").isNull()).isTrue();
		assertThat(body.get("error").get("code").asString()).isEqualTo("RATE_LIMITED");
		assertThat(Integer.parseInt(limited.getResponse().getHeader("Retry-After"))).isBetween(1, 60);
	}

	@Test
	void anotherSourceIsNotLimitedByTheFirst() throws Exception {
		for (int attempt = 1; attempt <= LIMIT + 1; attempt++) {
			login("10.2.0.1");
		}

		assertThat(login("10.2.0.2").getResponse().getStatus()).isEqualTo(401);
	}

	@Test
	void refreshHasAWindowOfItsOwn() throws Exception {
		for (int attempt = 1; attempt <= LIMIT; attempt++) {
			assertThat(refresh("10.3.0.1").getResponse().getStatus()).as("attempt %d", attempt).isEqualTo(401);
		}

		assertThat(refresh("10.3.0.1").getResponse().getStatus()).isEqualTo(429);
	}

	@Test
	void failedLoginsFromASharedSourceDoNotBlockTokenRefresh() throws Exception {
		for (int attempt = 1; attempt <= LIMIT; attempt++) {
			login("10.3.1.1");
		}
		assertThat(login("10.3.1.1").getResponse().getStatus()).isEqualTo(429);

		assertThat(refresh("10.3.1.1").getResponse().getStatus()).isEqualTo(401);
	}

	@Test
	void logoutIsNeverRateLimitedSoARevocationIsNeverRefused() throws Exception {
		for (int attempt = 1; attempt <= LIMIT; attempt++) {
			login("10.3.2.1");
			refresh("10.3.2.1");
		}

		for (int attempt = 1; attempt <= LIMIT + 1; attempt++) {
			assertThat(logout("10.3.2.1").getResponse().getStatus()).as("logout %d", attempt).isEqualTo(200);
		}
	}

	@Test
	void theWindowOpensAgainAfterAMinute() throws Exception {
		for (int attempt = 1; attempt <= LIMIT; attempt++) {
			login("10.4.0.1");
		}
		assertThat(login("10.4.0.1").getResponse().getStatus()).isEqualTo(429);

		authFixedClock.advanceBy(Duration.ofSeconds(61));

		assertThat(login("10.4.0.1").getResponse().getStatus()).isEqualTo(401);
	}

	@Test
	void aPercentEncodedPathIsLimitedLikeThePlainOne() throws Exception {
		// "/l%6Fgin" decodes to "/login" and reaches the login handler; it must spend the same budget.
		for (int attempt = 1; attempt <= LIMIT; attempt++) {
			assertThat(login("10.5.0.1", "/api/v1/auth/l%6Fgin", null).getResponse().getStatus())
					.as("attempt %d", attempt).isEqualTo(401);
		}

		assertThat(login("10.5.0.1", "/api/v1/auth/l%6Fgin", null).getResponse().getStatus()).isEqualTo(429);
	}

	@Test
	void aThrottledBrowserRequestCarriesCorsHeadersAndExposesRetryAfter() throws Exception {
		for (int attempt = 1; attempt <= LIMIT; attempt++) {
			login("10.6.0.1", "/api/v1/auth/login", BROWSER_ORIGIN);
		}

		MvcResult limited = login("10.6.0.1", "/api/v1/auth/login", BROWSER_ORIGIN);

		// Without these a cross-origin fetch rejects with a network error and the client never sees the 429.
		assertThat(limited.getResponse().getStatus()).isEqualTo(429);
		assertThat(limited.getResponse().getHeader("Access-Control-Allow-Origin")).isEqualTo(BROWSER_ORIGIN);
		assertThat(limited.getResponse().getHeader("Access-Control-Expose-Headers")).contains("Retry-After");
	}

	@Test
	void addressesInOneIpv6Slash64ShareOneWindow() throws Exception {
		for (int attempt = 1; attempt <= LIMIT; attempt++) {
			login("2001:db8:a:1::" + Integer.toHexString(attempt));
		}

		assertThat(login("2001:db8:a:1::ffff").getResponse().getStatus()).isEqualTo(429);
		assertThat(login("2001:db8:a:2::1").getResponse().getStatus()).isEqualTo(401);
	}

	private MvcResult login(String source) throws Exception {
		return login(source, "/api/v1/auth/login", null);
	}

	private MvcResult login(String source, String path, String origin) throws Exception {
		// URI.create keeps a percent-encoded path as sent; the String overload would re-encode the %.
		MockHttpServletRequestBuilder request = post(URI.create("http://localhost" + path))
				.with(r -> {
					r.setRemoteAddr(source);
					return r;
				});
		if (origin != null) {
			request.header("Origin", origin);
		}
		return mockMvc.perform(request
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"username\":\"nobody-" + UUID.randomUUID() + "\",\"password\":\"WrongPassword!\"}"))
				.andReturn();
	}

	private MvcResult refresh(String source) throws Exception {
		return mockMvc.perform(post("/api/v1/auth/refresh")
						.with(request -> {
							request.setRemoteAddr(source);
							return request;
						})
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"refresh_token\":\"" + UUID.randomUUID() + "\"}"))
				.andReturn();
	}

	private MvcResult logout(String source) throws Exception {
		return mockMvc.perform(post("/api/v1/auth/logout")
						.with(request -> {
							request.setRemoteAddr(source);
							return request;
						})
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"refresh_token\":\"" + UUID.randomUUID() + "\"}"))
				.andReturn();
	}
}
