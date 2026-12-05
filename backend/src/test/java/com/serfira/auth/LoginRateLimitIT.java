package com.serfira.auth;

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

import com.serfira.TestcontainersConfiguration;
import com.serfira.shared.clock.FixedClock;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * Per-source rate limit on the anonymous auth endpoints (task T47, ADR-023 D8 addendum): a fixed one-minute
 * window per client address on {@code POST /api/v1/auth/login|refresh|logout}, answered before the body is
 * read. It bounds what one source can spend on Argon2 verifications, including for usernames that do not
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
		assertThat(body.get("error").get("code").asText()).isEqualTo("RATE_LIMITED");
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
	void refreshAndLogoutCountAgainstTheSameWindow() throws Exception {
		for (int attempt = 1; attempt <= LIMIT / 2; attempt++) {
			assertThat(logout("10.3.0.1").getResponse().getStatus()).isEqualTo(200);
			assertThat(refresh("10.3.0.1").getResponse().getStatus()).isEqualTo(401);
		}

		assertThat(logout("10.3.0.1").getResponse().getStatus()).isEqualTo(429);
	}

	@Test
	void theWindowOpensAgainAfterAMinute() throws Exception {
		for (int attempt = 1; attempt <= LIMIT; attempt++) {
			logout("10.4.0.1");
		}
		assertThat(logout("10.4.0.1").getResponse().getStatus()).isEqualTo(429);

		authFixedClock.advanceBy(Duration.ofSeconds(61));

		assertThat(logout("10.4.0.1").getResponse().getStatus()).isEqualTo(200);
	}

	private MvcResult login(String source) throws Exception {
		return mockMvc.perform(post("/api/v1/auth/login")
						.with(request -> {
							request.setRemoteAddr(source);
							return request;
						})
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
