package com.serfira.shared.api;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.CorsProcessor;
import org.springframework.web.cors.DefaultCorsProcessor;
import org.springframework.web.filter.OncePerRequestFilter;

import com.serfira.shared.error.ApiError;
import com.serfira.shared.error.ErrorCode;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletException;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import tools.jackson.databind.ObjectMapper;

/**
 * Bounds every request body before authentication and before any converter reads it (T44).
 *
 * <p>A declared {@code Content-Length} above the cap is refused at once with 413 {@code PAYLOAD_TOO_LARGE},
 * without reading the body. A body without a declared length (chunked) is passed on behind an input stream
 * that throws {@link RequestBodyTooLargeException} once more than the cap has been read; the converter
 * reports that as an unreadable body and {@link GlobalExceptionHandler} answers 413 as well. A request the
 * security chain refuses first (401, 403) never has its body read, so it gets that answer instead.
 *
 * <p>The declared-length 413 is written before Spring Security's CORS filter runs, so the filter applies the
 * same CORS policy itself: an allowed browser origin can read the refusal instead of seeing a network error,
 * and a disallowed one is refused exactly as the security chain would refuse it.
 */
public class RequestBodyLimitFilter extends OncePerRequestFilter {

	private static final Logger LOGGER = LoggerFactory.getLogger(RequestBodyLimitFilter.class);

	private final long maxBytes;
	private final ObjectMapper objectMapper;
	private final CorsConfigurationSource corsConfigurationSource;
	private final CorsProcessor corsProcessor = new DefaultCorsProcessor();

	public RequestBodyLimitFilter(long maxBytes, ObjectMapper objectMapper,
			CorsConfigurationSource corsConfigurationSource) {
		if (maxBytes < 1) {
			throw new IllegalArgumentException("serfira.http.max-request-body-bytes must be at least 1");
		}
		this.maxBytes = maxBytes;
		this.objectMapper = objectMapper;
		this.corsConfigurationSource = corsConfigurationSource;
	}

	static String messageFor(long limit) {
		return "Request body exceeds " + limit + " bytes";
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
			throws ServletException, IOException {
		long declared = request.getContentLengthLong();
		if (declared > maxBytes) {
			LOGGER.warn("Rejected request body of {} bytes (limit {})", declared, maxBytes);
			CorsConfiguration cors = corsConfigurationSource.getCorsConfiguration(request);
			if (cors != null && !corsProcessor.processRequest(cors, request, response)) {
				return;
			}
			response.setStatus(HttpStatus.CONTENT_TOO_LARGE.value());
			response.setContentType(MediaType.APPLICATION_JSON_VALUE);
			objectMapper.writeValue(response.getWriter(),
					ApiResponse.fail(ApiError.of(ErrorCode.PAYLOAD_TOO_LARGE, messageFor(maxBytes))));
			return;
		}
		chain.doFilter(declared < 0 ? new BoundedBodyRequest(request, maxBytes) : request, response);
	}

	/** Hands out one {@link BoundedInputStream} over the container's stream, created on first use. */
	private static final class BoundedBodyRequest extends HttpServletRequestWrapper {

		private final long maxBytes;
		private ServletInputStream bounded;

		BoundedBodyRequest(HttpServletRequest request, long maxBytes) {
			super(request);
			this.maxBytes = maxBytes;
		}

		@Override
		public ServletInputStream getInputStream() throws IOException {
			if (bounded == null) {
				bounded = new BoundedInputStream(super.getInputStream(), maxBytes);
			}
			return bounded;
		}
	}

	/** Counts bytes read and fails once the count passes the cap. */
	private static final class BoundedInputStream extends ServletInputStream {

		private final ServletInputStream delegate;
		private final long maxBytes;
		private long count;

		BoundedInputStream(ServletInputStream delegate, long maxBytes) {
			this.delegate = delegate;
			this.maxBytes = maxBytes;
		}

		@Override
		public int read() throws IOException {
			int value = delegate.read();
			if (value >= 0) {
				count(1);
			}
			return value;
		}

		@Override
		public int read(byte[] buffer, int offset, int length) throws IOException {
			int read = delegate.read(buffer, offset, length);
			if (read > 0) {
				count(read);
			}
			return read;
		}

		private void count(int read) throws RequestBodyTooLargeException {
			count += read;
			if (count > maxBytes) {
				throw new RequestBodyTooLargeException(maxBytes);
			}
		}

		@Override
		public boolean isFinished() {
			return delegate.isFinished();
		}

		@Override
		public boolean isReady() {
			return delegate.isReady();
		}

		@Override
		public void setReadListener(ReadListener listener) {
			delegate.setReadListener(listener);
		}
	}
}
