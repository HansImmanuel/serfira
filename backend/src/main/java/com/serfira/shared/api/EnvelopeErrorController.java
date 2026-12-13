package com.serfira.shared.api;

import com.serfira.shared.error.ApiError;
import com.serfira.shared.error.ErrorCode;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Renders errors that never reach a controller in the standard {@link ApiResponse} envelope.
 *
 * <p>When a failure happens outside Spring MVC (a request rejected by Spring Security's firewall, an
 * exception thrown by a servlet filter, a {@code sendError} from the container), the servlet container
 * forwards the request to {@code /error}. Spring Boot's default handler there answers with its own JSON
 * shape ({@code timestamp}, {@code status}, {@code error}, {@code path}), so a client would have to parse two
 * error formats. Declaring this {@link ErrorController} replaces that default handler: every such error now
 * leaves as {@code {"data": null, "error": {"code": ..., "message": ...}}} with the status the container
 * chose.
 *
 * <p>The status is kept as the container chose it, including a code Spring's {@code HttpStatus} enum does
 * not list (a filter may send 499, for example): rewriting an unknown 4xx to 500 would blame the server for a
 * rejected request and log a server error that never happened.
 *
 * <p>The body is built from the status alone. The original exception and its message are logged for 5xx
 * errors but never written to the response, so no stack trace, exception class or internal detail can leak.
 *
 * <p>A client cannot reach this handler directly: a request for {@code /error} is a normal request dispatch
 * and the security filter chain denies it. Only the container's error dispatch is allowed through.
 */
@RestController
public class EnvelopeErrorController implements ErrorController {

	private static final Logger LOGGER = LoggerFactory.getLogger(EnvelopeErrorController.class);

	@RequestMapping("${server.error.path:${error.path:/error}}")
	public ResponseEntity<ApiResponse<Void>> error(HttpServletRequest request) {
		HttpStatusCode status = statusOf(request);
		if (status.is5xxServerError()) {
			Object exception = request.getAttribute(RequestDispatcher.ERROR_EXCEPTION);
			LOGGER.error("Container error dispatch answered {} for {}", status.value(),
					request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI),
					exception instanceof Throwable throwable ? throwable : null);
		}
		// The content type is set explicitly so the envelope is written even when the client's Accept header
		// does not list JSON: content negotiation failing here would turn the error into a second error.
		return ResponseEntity.status(status)
				.contentType(MediaType.APPLICATION_JSON)
				.body(ApiResponse.fail(ApiError.of(ErrorCodes.forStatus(status), messageFor(status))));
	}

	/**
	 * The status the container dispatched with. Any 4xx or 5xx code is kept, listed in {@code HttpStatus} or
	 * not; a missing, malformed or non-error status means the error was not described, so it is a 500.
	 */
	private static HttpStatusCode statusOf(HttpServletRequest request) {
		Object code = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
		if (code instanceof Integer value && value >= 400 && value <= 599) {
			return HttpStatusCode.valueOf(value);
		}
		return HttpStatusCode.valueOf(500);
	}

	private static String messageFor(HttpStatusCode status) {
		return switch (status.value()) {
			case 401 -> "Valid bearer token required";
			case 403 -> "Access denied";
			case 404 -> "Resource not found";
			case 413 -> "Request body too large";
			case 429 -> "Too many requests; retry later";
			default -> status.is5xxServerError() ? "Internal server error" : "Request could not be processed";
		};
	}

	/** Shared mapping from an HTTP status to the envelope's error code, for errors that carry only a status. */
	static final class ErrorCodes {

		private ErrorCodes() {
		}

		/** Matches on the numeric code, so a status outside the {@code HttpStatus} enum still maps by series. */
		static ErrorCode forStatus(HttpStatusCode status) {
			if (!status.is4xxClientError()) {
				return ErrorCode.INTERNAL_ERROR;
			}
			return switch (status.value()) {
				case 401 -> ErrorCode.UNAUTHORIZED;
				case 403 -> ErrorCode.FORBIDDEN;
				case 404 -> ErrorCode.NOT_FOUND;
				case 413 -> ErrorCode.PAYLOAD_TOO_LARGE;
				case 429 -> ErrorCode.RATE_LIMITED;
				default -> ErrorCode.VALIDATION_ERROR;
			};
		}
	}
}
