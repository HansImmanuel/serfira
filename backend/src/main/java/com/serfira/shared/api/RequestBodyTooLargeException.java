package com.serfira.shared.api;

import java.io.IOException;

/**
 * Thrown by the input stream {@link RequestBodyLimitFilter} wraps around a body with no declared length, once
 * more than the cap has been read. It surfaces through the message converter as the cause of an unreadable
 * body, which {@link GlobalExceptionHandler} answers with 413 {@code PAYLOAD_TOO_LARGE} (T44).
 */
public class RequestBodyTooLargeException extends IOException {

	private static final long serialVersionUID = 1L;

	private final long limit;

	public RequestBodyTooLargeException(long limit) {
		super("request body exceeds " + limit + " bytes");
		this.limit = limit;
	}

	public long limit() {
		return limit;
	}

	/** The first {@code RequestBodyTooLargeException} in the cause chain of {@code throwable}, or {@code null}. */
	static RequestBodyTooLargeException findIn(Throwable throwable) {
		for (Throwable current = throwable; current != null; current = current.getCause()) {
			if (current instanceof RequestBodyTooLargeException tooLarge) {
				return tooLarge;
			}
			if (current.getCause() == current) {
				return null;
			}
		}
		return null;
	}
}
