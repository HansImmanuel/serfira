package com.serfira.shared.api;

import com.serfira.shared.error.ApiError;
import com.serfira.shared.error.ErrorCode;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.webmvc.error.ErrorController;
import org.springframework.http.HttpStatus;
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
		HttpStatus status = statusOf(request);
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

	private static HttpStatus statusOf(HttpServletRequest request) {
		Object code = request.getAttribute(RequestDispatcher.ERROR_STATUS_CODE);
		if (code instanceof Integer value) {
			HttpStatus status = HttpStatus.resolve(value);
			if (status != null && status.isError()) {
				return status;
			}
		}
		return HttpStatus.INTERNAL_SERVER_ERROR;
	}

	private static String messageFor(HttpStatus status) {
		return switch (status) {
			case UNAUTHORIZED -> "Valid bearer token required";
			case FORBIDDEN -> "Access denied";
			case NOT_FOUND -> "Resource not found";
			case CONTENT_TOO_LARGE -> "Request body too large";
			case TOO_MANY_REQUESTS -> "Too many requests; retry later";
			default -> status.is5xxServerError() ? "Internal server error" : "Request could not be processed";
		};
	}

	/** Shared mapping from an HTTP status to the envelope's error code, for errors that carry only a status. */
	static final class ErrorCodes {

		private ErrorCodes() {
		}

		static ErrorCode forStatus(HttpStatus status) {
			if (!status.is4xxClientError()) {
				return ErrorCode.INTERNAL_ERROR;
			}
			return switch (status) {
				case UNAUTHORIZED -> ErrorCode.UNAUTHORIZED;
				case FORBIDDEN -> ErrorCode.FORBIDDEN;
				case NOT_FOUND -> ErrorCode.NOT_FOUND;
				case CONTENT_TOO_LARGE -> ErrorCode.PAYLOAD_TOO_LARGE;
				case TOO_MANY_REQUESTS -> ErrorCode.RATE_LIMITED;
				default -> ErrorCode.VALIDATION_ERROR;
			};
		}
	}
}
