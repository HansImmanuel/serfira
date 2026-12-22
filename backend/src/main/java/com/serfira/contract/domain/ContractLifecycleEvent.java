package com.serfira.contract.domain;

import com.serfira.shared.audit.ImmutableAuditable;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import java.time.OffsetDateTime;
import java.util.Objects;
import java.util.UUID;

/**
 * One recorded transition of a contract's status: which one, when it was recorded, and what caused it.
 * Append-only. The status of a contract at an instant T is the resulting status of its event with the highest
 * {@code sequence_no} recorded before T; {@code contract.status} only says what the contract is now.
 *
 * <p>The factories mirror the table's CHECK constraints, so an event the database would reject cannot be built
 * in memory. {@link ContractLifecycleCause#UNRECORDED} is reserved for rows backfilled by the migration and has
 * no factory.
 */
@Entity
@Table(name = "contract_lifecycle_event")
public class ContractLifecycleEvent extends ImmutableAuditable {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	@Column(name = "id", nullable = false, updatable = false)
	private UUID id;

	@Column(name = "contract_id", nullable = false, updatable = false)
	private UUID contractId;

	@Column(name = "sequence_no", nullable = false, updatable = false)
	private int sequenceNo;

	@Enumerated(EnumType.STRING)
	@Column(name = "event_type", nullable = false, updatable = false, length = 20)
	private ContractLifecycleEventType eventType;

	@Enumerated(EnumType.STRING)
	@Column(name = "closed_reason", updatable = false, length = 20)
	private ClosedReason closedReason;

	@Enumerated(EnumType.STRING)
	@Column(name = "cause_type", nullable = false, updatable = false, length = 30)
	private ContractLifecycleCause causeType;

	@Column(name = "cause_id", updatable = false)
	private UUID causeId;

	@Column(name = "recorded_at", nullable = false, updatable = false)
	private OffsetDateTime recordedAt;

	protected ContractLifecycleEvent() {
		// JPA
	}

	private ContractLifecycleEvent(UUID contractId, int sequenceNo, ContractLifecycleEventType eventType,
			ClosedReason closedReason, ContractLifecycleCause causeType, UUID causeId, OffsetDateTime recordedAt) {
		this.contractId = Objects.requireNonNull(contractId, "contractId");
		this.sequenceNo = sequenceNo;
		this.eventType = eventType;
		this.closedReason = closedReason;
		this.causeType = causeType;
		this.causeId = causeId;
		this.recordedAt = Objects.requireNonNull(recordedAt, "recordedAt");
	}

	/** The first event of every contract. */
	public static ContractLifecycleEvent activated(UUID contractId, OffsetDateTime recordedAt) {
		return new ContractLifecycleEvent(contractId, 1, ContractLifecycleEventType.ACTIVATED, null,
				ContractLifecycleCause.ACTIVATION, null, recordedAt);
	}

	/**
	 * A MATURITY close caused by a payment, a credit application or a penalty adjustment, or a SETTLEMENT close
	 * caused by a settlement.
	 */
	public static ContractLifecycleEvent closed(UUID contractId, int sequenceNo, ClosedReason reason,
			ContractLifecycleCause cause, UUID causeId, OffsetDateTime recordedAt) {
		Objects.requireNonNull(reason, "reason");
		Objects.requireNonNull(cause, "cause");
		Objects.requireNonNull(causeId, "causeId");
		boolean allowed = switch (reason) {
			case MATURITY -> cause == ContractLifecycleCause.PAYMENT
					|| cause == ContractLifecycleCause.CREDIT_APPLICATION
					|| cause == ContractLifecycleCause.PENALTY_ADJUSTMENT;
			case SETTLEMENT -> cause == ContractLifecycleCause.SETTLEMENT;
		};
		if (!allowed) {
			throw new IllegalArgumentException("a " + reason + " close cannot be caused by " + cause);
		}
		return new ContractLifecycleEvent(contractId, requireAfterActivation(sequenceNo),
				ContractLifecycleEventType.CLOSED, reason, cause, causeId, recordedAt);
	}

	/** The undoing of a MATURITY close by the void of the given payment. */
	public static ContractLifecycleEvent reopened(UUID contractId, int sequenceNo, UUID voidedPaymentId,
			OffsetDateTime recordedAt) {
		return new ContractLifecycleEvent(contractId, requireAfterActivation(sequenceNo),
				ContractLifecycleEventType.REOPENED, null, ContractLifecycleCause.PAYMENT_VOID,
				Objects.requireNonNull(voidedPaymentId, "voidedPaymentId"), recordedAt);
	}

	/** The termination of a contract by its write-off. */
	public static ContractLifecycleEvent terminated(UUID contractId, int sequenceNo, OffsetDateTime recordedAt) {
		return new ContractLifecycleEvent(contractId, requireAfterActivation(sequenceNo),
				ContractLifecycleEventType.TERMINATED, null, ContractLifecycleCause.WRITE_OFF, null, recordedAt);
	}

	private static int requireAfterActivation(int sequenceNo) {
		if (sequenceNo < 2) {
			throw new IllegalArgumentException("only the activation can be event 1, but got " + sequenceNo);
		}
		return sequenceNo;
	}

	public UUID getId() {
		return id;
	}

	public UUID getContractId() {
		return contractId;
	}

	public int getSequenceNo() {
		return sequenceNo;
	}

	public ContractLifecycleEventType getEventType() {
		return eventType;
	}

	public ClosedReason getClosedReason() {
		return closedReason;
	}

	public ContractLifecycleCause getCauseType() {
		return causeType;
	}

	public UUID getCauseId() {
		return causeId;
	}

	public OffsetDateTime getRecordedAt() {
		return recordedAt;
	}

	/** The status this event leaves the contract in. */
	public ContractStatus resultingStatus() {
		return eventType.resultingStatus();
	}
}
