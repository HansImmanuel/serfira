package com.serfira.settlement.infrastructure;

import com.serfira.settlement.domain.SettlementAllocation;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public interface SettlementAllocationRepository extends JpaRepository<SettlementAllocation, UUID> {

	/** Σ allocation per installment over the settlements executed before {@code before}. */
	@Query("""
			select new com.serfira.settlement.infrastructure.SettledInstallmentTotal(a.installmentId, sum(a.amount))
			from SettlementAllocation a, Settlement s
			where s.id = a.settlementId and s.executedAt < :before
			group by a.installmentId
			""")
	List<SettledInstallmentTotal> sumSettledByInstallmentBefore(@Param("before") OffsetDateTime before);
}
