package com.serfira.shared.outbox;

import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

	/**
	 * Locks and returns up to {@code limit} {@code PENDING} rows in publish order (ADR-027). {@code SKIP LOCKED}
	 * makes a concurrent claimer take the next rows instead of waiting for, or re-reading, these.
	 */
	@Query(value = """
			select * from outbox_events where status = 'PENDING'
			order by created_at, id
			limit :limit
			for update skip locked""", nativeQuery = true)
	List<OutboxEvent> claimPending(@Param("limit") int limit);

	/**
	 * Deletes up to {@code limit} {@code SENT} rows delivered before {@code cutoff}, oldest delivery first, and
	 * returns how many were deleted. Used by the cleanup job, one page per transaction. {@code PENDING} and
	 * {@code FAILED} rows are never deleted.
	 *
	 * <p>A row another transaction holds (an operator re-driving it back to {@code PENDING}) is skipped rather
	 * than waited for, and the status test is repeated on the outer {@code DELETE}, so a row re-driven and
	 * committed after this statement began is re-checked against its new status and kept.
	 */
	@Modifying
	@Query(value = """
			delete from outbox_events
			where status = 'SENT' and sent_at < :cutoff
				and id in (
					select id from outbox_events
					where status = 'SENT' and sent_at < :cutoff
					order by sent_at, id
					limit :limit
					for update skip locked
				)""", nativeQuery = true)
	int deleteSentBatch(@Param("cutoff") OffsetDateTime cutoff, @Param("limit") int limit);
}
