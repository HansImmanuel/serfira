package com.serfira.reporting.application;

import com.serfira.shared.error.ErrorCode;
import com.serfira.shared.error.SerfiraException;
import org.springframework.http.HttpStatus;

/**
 * 400 — the aging or outstanding report was asked over HTTP for an {@code as_of} other than today. The endpoints
 * serve today only: any other date is rejected rather than silently ignored.
 */
public final class InvalidAsOfDateException extends SerfiraException {

	public InvalidAsOfDateException(String message) {
		super(ErrorCode.INVALID_AS_OF_DATE, HttpStatus.BAD_REQUEST, message);
	}
}
