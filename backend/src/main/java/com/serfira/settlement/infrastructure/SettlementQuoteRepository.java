package com.serfira.settlement.infrastructure;

import com.serfira.settlement.domain.SettlementQuote;
import com.serfira.settlement.domain.SettlementQuoteStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

/**
 * Persistence for {@link SettlementQuote} (E1, task T12). The quote's component columns are immutable at
 * the database level (V5 {@code trg_settlement_quote_mutability}); this repository only persists a new
 * QUOTED row — T13 loads and transitions it.
 */
public interface SettlementQuoteRepository extends JpaRepository<SettlementQuote, UUID> {

	/**
	 * The quote's current status, read from the database. A scalar query, so it is never answered from an entity
	 * already loaded in the persistence context: settlement execution uses it to see an execution that committed
	 * while it waited for the contract lock.
	 */
	@Query("select q.status from SettlementQuote q where q.id = :id")
	SettlementQuoteStatus findStatusById(@Param("id") UUID id);
}
