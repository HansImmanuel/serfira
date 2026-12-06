package com.serfira.shared.money;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.exc.MismatchedInputException;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

/**
 * Money and rate strings are rejected by length before Jackson validates their digits, so malformed
 * input costs linear time whatever Jackson version is on the classpath.
 */
class BoundedBigDecimalDeserializerTest {

	private final JsonMapper mapper = JsonMapper.builder().addModule(new BigDecimalStringModule()).build();

	@Test
	void acceptsMaximumMoneyString() {
		Amount amount = mapper.readValue("{\"amount\":\"99999999999999999.99\"}", Amount.class);

		assertThat(amount.amount()).isEqualTo(new BigDecimal("99999999999999999.99"));
	}

	@Test
	void acceptsJsonNumber() {
		Amount amount = mapper.readValue("{\"amount\":1500.50}", Amount.class);

		assertThat(amount.amount()).isEqualTo(new BigDecimal("1500.50"));
	}

	@Test
	void acceptsStringOfExactly64Characters() {
		String text = "1".repeat(64);

		Amount amount = mapper.readValue("{\"amount\":\"" + text + "\"}", Amount.class);

		assertThat(amount.amount()).isEqualTo(new BigDecimal(text));
	}

	@Test
	void rejectsStringLongerThan64Characters() {
		String json = "{\"amount\":\"" + "1".repeat(65) + "\"}";

		assertThatThrownBy(() -> mapper.readValue(json, Amount.class))
				.isInstanceOf(MismatchedInputException.class);
	}

	@Test
	void rejectsPathologicalStringInLinearTime() {
		String json = "{\"amount\":\"" + "1".repeat(64_000) + "x\"}";

		assertTimeoutPreemptively(Duration.ofMillis(500), () -> assertThatThrownBy(
				() -> mapper.readValue(json, Amount.class)).isInstanceOf(MismatchedInputException.class));
	}

	private record Amount(BigDecimal amount) {
	}
}
