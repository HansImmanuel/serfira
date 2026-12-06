package com.serfira.shared.money;

import tools.jackson.core.JacksonException;
import tools.jackson.core.JsonParser;
import tools.jackson.core.JsonToken;
import tools.jackson.databind.DeserializationContext;
import tools.jackson.databind.deser.jdk.NumberDeserializers;

import java.math.BigDecimal;

/**
 * Rejects an over-long JSON string bound to a {@link BigDecimal} before Jackson's own deserializer
 * checks its digits. That check is not linear in the string length on every Jackson version, so the
 * length bound keeps malformed money cheap to reject whatever version is on the classpath.
 *
 * <p>Money is {@code NUMERIC(19,2)} (at most 21 characters with sign and point) and rates are
 * {@code NUMERIC(7,4)}, so {@value #MAX_TEXT_LENGTH} characters leaves ample slack for every
 * legitimate value. JSON number tokens pass through unchanged.
 */
final class BoundedBigDecimalDeserializer extends NumberDeserializers.BigDecimalDeserializer {

	static final int MAX_TEXT_LENGTH = 64;

	@Override
	public BigDecimal deserialize(JsonParser parser, DeserializationContext context) throws JacksonException {
		if (parser.hasToken(JsonToken.VALUE_STRING) && parser.getStringLength() > MAX_TEXT_LENGTH) {
			// The offending text is deliberately not echoed: it can be arbitrarily long.
			return (BigDecimal) context.handleWeirdStringValue(BigDecimal.class, "<over-long>",
					"decimal text longer than %d characters", MAX_TEXT_LENGTH);
		}
		return super.deserialize(parser, context);
	}
}
