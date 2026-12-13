package com.serfira.shared.api;

import jakarta.servlet.RequestDispatcher;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class EnvelopeErrorControllerTest {

	private final EnvelopeErrorController controller = new EnvelopeErrorController();

	@ParameterizedTest
	@CsvSource({
			"400, VALIDATION_ERROR, Request could not be processed",
			"401, UNAUTHORIZED, Valid bearer token required",
			"403, FORBIDDEN, Access denied",
			"404, NOT_FOUND, Resource not found",
			"405, VALIDATION_ERROR, Request could not be processed",
			"413, PAYLOAD_TOO_LARGE, Request body too large",
			"429, RATE_LIMITED, Too many requests; retry later",
			"499, VALIDATION_ERROR, Request could not be processed",
			"500, INTERNAL_ERROR, Internal server error",
			"503, INTERNAL_ERROR, Internal server error",
			"599, INTERNAL_ERROR, Internal server error"
	})
	void theContainerStatusIsKeptAndMappedToAStableCode(int status, String code, String message) {
		ResponseEntity<ApiResponse<Void>> response = controller.error(errorDispatch(status, null));

		assertThat(response.getStatusCode().value()).isEqualTo(status);
		assertThat(response.getHeaders().getContentType()).isEqualTo(MediaType.APPLICATION_JSON);
		assertThat(response.getBody().data()).isNull();
		assertThat(response.getBody().error().code()).isEqualTo(code);
		assertThat(response.getBody().error().message()).isEqualTo(message);
	}

	@Test
	void anExceptionFromAFilterNeverReachesTheBody() {
		MockHttpServletRequest request = errorDispatch(500,
				new IllegalStateException("jdbc:postgresql://db:5432/serfira password=secret"));

		ResponseEntity<ApiResponse<Void>> response = controller.error(request);

		assertThat(response.getStatusCode().value()).isEqualTo(500);
		assertThat(response.getBody().error().code()).isEqualTo("INTERNAL_ERROR");
		assertThat(response.getBody().error().message()).isEqualTo("Internal server error");
		assertThat(response.getBody().toString()).doesNotContain("secret").doesNotContain("IllegalStateException");
	}

	@Test
	void aMissingNonErrorOrOutOfRangeStatusIsTreatedAsAnInternalError() {
		assertThat(controller.error(new MockHttpServletRequest()).getStatusCode().value()).isEqualTo(500);
		assertThat(controller.error(errorDispatch(200, null)).getStatusCode().value()).isEqualTo(500);
		assertThat(controller.error(errorDispatch(600, null)).getStatusCode().value()).isEqualTo(500);
	}

	private static MockHttpServletRequest errorDispatch(int status, Throwable exception) {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/error");
		request.setAttribute(RequestDispatcher.ERROR_STATUS_CODE, status);
		request.setAttribute(RequestDispatcher.ERROR_REQUEST_URI, "/api/v1/contracts");
		if (exception != null) {
			request.setAttribute(RequestDispatcher.ERROR_EXCEPTION, exception);
		}
		return request;
	}
}
