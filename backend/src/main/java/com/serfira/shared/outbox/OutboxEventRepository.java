package com.serfira.shared.outbox;

import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OutboxEventRepository extends JpaRepository<OutboxEvent, UUID> {

	/** Stored names of the event types this version can map, bound as one list parameter of the claim. */
	List<String> KNOWN_EVENT_TYPES = Arrays.stream(OutboxEventType.values()).map(Enum::name).toList();

	/** Stored names of the aggregate types this version can map, bound as one list parameter of the claim. */
	List<String> KNOWN_AGGREGATE_TYPES = Arrays.stream(OutboxAggregateType.values()).map(Enum::name).toList();

	/**
	 * Locks and returns up to {@code limit} {@code PENDING} rows in publish order (ADR-027) that are due at
	 * {@code now} and whose event and aggregate types this version can map.
	 */
	default List<OutboxEvent> claimPending(OffsetDateTime now, int limit) {
		return claimPendingOfTypes(KNOWN_EVENT_TYPES, KNOWN_AGGREGATE_TYPES, now, limit);
	}

	/**
	 * Locks and returns up to {@code limit} {@code PENDING} rows of the given types that are due at {@code now},
	 * in publish order. {@code SKIP LOCKED} makes a concurrent claimer take the next rows instead of waiting for,
	 * or re-reading, these.
	 *
	 * <p>A row is due when it has no scheduled attempt ({@code next_attempt_at} null: never failed, or re-driven
	 * by hand) or its scheduled attempt is not in the future. A row backing off after a failed delivery is left out
	 * and does not count against {@code limit}. {@code now} comes from the application clock, not the database,
	 * so the schedule follows the same time the publisher used to set it.
	 *
	 * <p>The type filter keeps a row this version cannot map out of the result. During a rolling deploy a newer
	 * instance can write an event or aggregate type an older one does not know; mapping that row to the entity
	 * would throw and fail the whole claim on every tick, so known rows would stop flowing too. Such a row is not
	 * locked and not counted against {@code limit}: it stays {@code PENDING}, untouched, for an instance that
	 * knows its type.
	 *
	 * <p>The status stays a literal because this query is only ever the {@code PENDING} claim ({@code FAILED} rows
	 * are re-driven by hand), and a literal lets the planner aim at the small {@code PENDING} slice of
	 * {@code idx_outbox_status_created} even under a generic prepared-statement plan. The columns are listed so the
	 * claim does not depend on columns a newer version may add.
	 */
	@Query(value = """
			select id, aggregate_type, aggregate_id, event_type, payload_json, status, sent_at, retry_count,
				next_attempt_at, created_at, created_by, updated_at, updated_by
			from outbox_events
			where status = 'PENDING'
				and event_type in (:eventTypes)
				and aggregate_type in (:aggregateTypes)
				and (next_attempt_at is null or next_attempt_at <= :now)
			order by created_at, id
			limit :limit
			for update skip locked""", nativeQuery = true)
	List<OutboxEvent> claimPendingOfTypes(@Param("eventTypes") Collection<String> eventTypes,
			@Param("aggregateTypes") Collection<String> aggregateTypes, @Param("now") OffsetDateTime now,
			@Param("limit") int limit);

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
