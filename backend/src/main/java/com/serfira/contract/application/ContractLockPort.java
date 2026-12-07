package com.serfira.contract.application;

import java.util.UUID;

/**
 * Row locks on a contract that other modules take at the start of a use case, before any other read of the
 * contract in their transaction.
 *
 * <p>A payment that is entirely excess writes no installment and no contract row; it only books an AVAILABLE
 * {@code contract_credit}. A settlement execution consumes all available credit and then closes the contract. Without
 * a lock the two touch disjoint rows, both commit, and the closed contract keeps AVAILABLE credit nobody can use. The
 * payment therefore holds a shared lock and the settlement an exclusive one: whichever comes second waits for the
 * first to commit and then reads its result. A settlement that waited sees the new credit and fails as stale; a
 * payment that waited sees the contract closed and is rejected.
 *
 * <p>Both methods join the caller's transaction and hold the lock until it ends.
 */
public interface ContractLockPort {

	/**
	 * Takes a shared lock on the contract for a payment. Payments on the same contract do not wait for each other;
	 * a payment waits only while a settlement (or another exclusive locker) holds the contract.
	 *
	 * @throws ContractNotFoundException if the contract does not exist
	 */
	void lockForPayment(UUID contractId);

	/**
	 * Takes an exclusive lock on the contract for a settlement execution. It waits for every uncommitted payment
	 * holding {@link #lockForPayment}, so the credit those payments booked is visible to the settlement's reads.
	 *
	 * @throws ContractNotFoundException if the contract does not exist
	 */
	void lockForSettlement(UUID contractId);
}
