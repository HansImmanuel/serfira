package com.serfira.shared.api;

import java.io.IOException;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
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
 * reports that as an unreadable body and {@link GlobalExceptionHandler} answers 413 as well.
 */
public class RequestBodyLimitFilter extends OncePerRequestFilter {

	private static final Logger LOGGER = LoggerFactory.getLogger(RequestBodyLimitFilter.class);

	private final long maxBytes;
	private final ObjectMapper objectMapper;

	public RequestBodyLimitFilter(long maxBytes, ObjectMapper objectMapper) {
		if (maxBytes < 1) {
			throw new IllegalArgumentException("serfira.http.max-request-body-bytes must be at least 1");
		}
		this.maxBytes = maxBytes;
		this.objectMapper = objectMapper;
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
