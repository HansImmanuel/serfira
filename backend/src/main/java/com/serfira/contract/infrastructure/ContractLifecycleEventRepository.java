package com.serfira.contract.infrastructure;

import com.serfira.contract.domain.ContractLifecycleEvent;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Persistence for {@link ContractLifecycleEvent}. Rows are append-only: only inserts and reads. */
public interface ContractLifecycleEventRepository extends JpaRepository<ContractLifecycleEvent, UUID> {

	/** The contract's most recent event, which describes its current status. */
	Optional<ContractLifecycleEvent> findTopByContractIdOrderBySequenceNoDesc(UUID contractId);

	/**
	 * For every contract with an event recorded before {@code before}, its last such event: the one that
	 * describes the contract's status at that instant.
	 */
	@Query("""
			select e from ContractLifecycleEvent e
			where e.recordedAt < :before
				and e.sequenceNo = (
					select max(later.sequenceNo) from ContractLifecycleEvent later
					where later.contractId = e.contractId and later.recordedAt < :before)
			""")
	List<ContractLifecycleEvent> findLastEventPerContractBefore(@Param("before") OffsetDateTime before);

	/** When each contract was activated, for the contracts activated before {@code before}. */
	@Query("""
			select e from ContractLifecycleEvent e
			where e.sequenceNo = 1 and e.recordedAt < :before
			""")
	List<ContractLifecycleEvent> findActivationsBefore(@Param("before") OffsetDateTime before);
}
