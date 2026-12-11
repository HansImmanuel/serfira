package com.serfira.contract.application;

import com.serfira.shared.error.ErrorCode;
import com.serfira.shared.error.SerfiraException;
import org.springframework.http.HttpStatus;

/**
 * 409 {@code CONCURRENT_MODIFICATION}: the client asked to change a contract based on a version it read
 * earlier, and the contract has changed since. The client reloads the contract and decides again, so one
 * operator's change is never silently overwritten by another's.
 */
public final class ContractVersionMismatchException extends SerfiraException {

	public ContractVersionMismatchException(String contractNo, long expectedVersion, long currentVersion) {
		super(ErrorCode.CONCURRENT_MODIFICATION, HttpStatus.CONFLICT,
				"Contract " + contractNo + " changed since it was read (version " + expectedVersion
						+ ", now " + currentVersion + "); refresh and retry");
	}
}
