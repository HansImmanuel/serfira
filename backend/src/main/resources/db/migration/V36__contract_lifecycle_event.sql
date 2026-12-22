-- =====================================================================================
-- Serfira Core — V36: contract lifecycle history
-- -------------------------------------------------------------------------------------
-- contract.status says only what a contract is now. A MATURITY close is undone by a
-- payment void, which clears closed_at and closed_reason, so the contract row cannot say
-- whether the contract was closed on a past day. Reports computed for a past date need
-- that answer.
--
-- contract_lifecycle_event is an append-only record of every status transition: which
-- one, when it was recorded, and what caused it. The status of a contract at an instant
-- T is that of its last event (highest sequence_no) recorded before T.
--
--   ACTIVATED   DRAFT -> ACTIVE            cause ACTIVATION
--   CLOSED      ACTIVE -> CLOSED           MATURITY: cause PAYMENT, CREDIT_APPLICATION or
--                                         PENALTY_ADJUSTMENT, with the causing row's id;
--                                         SETTLEMENT: cause SETTLEMENT, with its id
--   REOPENED    CLOSED/MATURITY -> ACTIVE  cause PAYMENT_VOID, with the voided payment's id
--   TERMINATED  ACTIVE -> TERMINATED       cause WRITE_OFF (the write-off is the contract's own
--                                         record, so no id)
--
-- A deferred constraint trigger checks at commit that a contract whose status changed has
-- a last event describing exactly that status, so a transition that forgets its event
-- fails instead of leaving a gap in the history.
--
-- Existing contracts are backfilled from what the database still holds: the activation
-- journal entry, and closed_at / closed_reason for contracts that are closed now. The
-- close-and-reopen history before this migration is not recoverable. A MATURITY close
-- whose cause is not recorded anywhere is backfilled with cause UNRECORDED.
-- =====================================================================================

CREATE TABLE contract_lifecycle_event (
    id             UUID         PRIMARY KEY DEFAULT gen_random_uuid(),
    contract_id    UUID         NOT NULL REFERENCES contract (id),
    sequence_no    INTEGER      NOT NULL,
    event_type     VARCHAR(20)  NOT NULL,
    closed_reason  VARCHAR(20)  NULL,
    cause_type     VARCHAR(30)  NOT NULL,
    cause_id       UUID         NULL,
    recorded_at    TIMESTAMPTZ  NOT NULL,
    created_at     TIMESTAMPTZ  NOT NULL,
    created_by     UUID         NULL REFERENCES app_user (id),
    CONSTRAINT uk_contract_lifecycle_sequence UNIQUE (contract_id, sequence_no),
    CONSTRAINT ck_contract_lifecycle_sequence CHECK (sequence_no >= 1),
    CONSTRAINT ck_contract_lifecycle_event_type
        CHECK (event_type IN ('ACTIVATED', 'CLOSED', 'REOPENED', 'TERMINATED')),
    CONSTRAINT ck_contract_lifecycle_cause_type
        CHECK (cause_type IN ('ACTIVATION', 'PAYMENT', 'CREDIT_APPLICATION', 'PENALTY_ADJUSTMENT',
                              'SETTLEMENT', 'PAYMENT_VOID', 'WRITE_OFF', 'UNRECORDED')),
    -- A contract is activated exactly once, and nothing can happen to it before that.
    CONSTRAINT ck_contract_lifecycle_activation_first
        CHECK ((event_type = 'ACTIVATED') = (sequence_no = 1)),
    CONSTRAINT ck_contract_lifecycle_closed_reason
        CHECK ((event_type = 'CLOSED' AND closed_reason IN ('MATURITY', 'SETTLEMENT'))
            OR (event_type <> 'CLOSED' AND closed_reason IS NULL)),
    CONSTRAINT ck_contract_lifecycle_cause
        CHECK ((event_type = 'ACTIVATED' AND cause_type = 'ACTIVATION' AND cause_id IS NULL)
            OR (event_type = 'CLOSED' AND closed_reason = 'MATURITY'
                AND cause_type IN ('PAYMENT', 'CREDIT_APPLICATION', 'PENALTY_ADJUSTMENT')
                AND cause_id IS NOT NULL)
            OR (event_type = 'CLOSED' AND closed_reason = 'SETTLEMENT'
                AND cause_type = 'SETTLEMENT' AND cause_id IS NOT NULL)
            OR (event_type = 'CLOSED' AND cause_type = 'UNRECORDED' AND cause_id IS NULL)
            OR (event_type = 'REOPENED' AND cause_type = 'PAYMENT_VOID' AND cause_id IS NOT NULL)
            OR (event_type = 'TERMINATED' AND cause_type = 'WRITE_OFF' AND cause_id IS NULL))
);

CREATE TRIGGER trg_contract_lifecycle_event_immutable
    BEFORE UPDATE OR DELETE ON contract_lifecycle_event
    FOR EACH ROW EXECUTE FUNCTION block_modification();

-- ---------------------------------------------------------------------------------------
-- Backfill. Contracts are created as DRAFT, so every non-DRAFT contract was activated.
-- ---------------------------------------------------------------------------------------
INSERT INTO contract_lifecycle_event
    (contract_id, sequence_no, event_type, closed_reason, cause_type, cause_id, recorded_at, created_at)
SELECT c.id, 1, 'ACTIVATED', NULL, 'ACTIVATION', NULL,
       COALESCE(activation.posted_at, c.created_at), COALESCE(activation.posted_at, c.created_at)
FROM contract c
LEFT JOIN LATERAL (
    SELECT min(e.posted_at) AS posted_at
    FROM journal_entry e
    WHERE e.ref_type = 'CONTRACT_ACTIVATION' AND e.ref_id = c.id AND e.reversal_of_id IS NULL
) activation ON TRUE
WHERE c.status <> 'DRAFT';

INSERT INTO contract_lifecycle_event
    (contract_id, sequence_no, event_type, closed_reason, cause_type, cause_id, recorded_at, created_at)
SELECT c.id, 2,
       CASE WHEN c.status = 'TERMINATED' THEN 'TERMINATED' ELSE 'CLOSED' END,
       CASE WHEN c.status = 'CLOSED' THEN c.closed_reason END,
       CASE
           WHEN c.status = 'TERMINATED' THEN 'WRITE_OFF'
           WHEN c.closed_reason = 'SETTLEMENT' AND first_settlement.id IS NOT NULL THEN 'SETTLEMENT'
           ELSE 'UNRECORDED'
       END,
       CASE WHEN c.status = 'CLOSED' AND c.closed_reason = 'SETTLEMENT' THEN first_settlement.id END,
       COALESCE(c.closed_at, c.updated_at), COALESCE(c.closed_at, c.updated_at)
FROM contract c
LEFT JOIN LATERAL (
    SELECT s.id
    FROM settlement s
    WHERE s.contract_id = c.id
    ORDER BY s.executed_at, s.id
    LIMIT 1
) first_settlement ON TRUE
WHERE c.status IN ('CLOSED', 'TERMINATED');

-- ---------------------------------------------------------------------------------------
-- Every status change must be described by the contract's last event. Deferred to commit,
-- so the application may write the event and the contract update in either order within
-- one transaction. The contract row is read again at commit rather than taken from NEW, so
-- a later update of the same row in that transaction is judged by its final state.
-- ---------------------------------------------------------------------------------------
CREATE FUNCTION check_contract_lifecycle_matches_status() RETURNS trigger AS $$
DECLARE
    current_status        VARCHAR(20);
    current_closed_reason VARCHAR(20);
    last_event_type       VARCHAR(20);
    last_closed_reason    VARCHAR(20);
    last_status           VARCHAR(20);
BEGIN
    SELECT c.status, c.closed_reason INTO current_status, current_closed_reason
    FROM contract c WHERE c.id = NEW.id;

    IF current_status IS NULL OR current_status = 'DRAFT' THEN
        RETURN NULL;
    END IF;

    SELECT e.event_type, e.closed_reason INTO last_event_type, last_closed_reason
    FROM contract_lifecycle_event e
    WHERE e.contract_id = NEW.id
    ORDER BY e.sequence_no DESC
    LIMIT 1;

    last_status := CASE last_event_type
        WHEN 'ACTIVATED' THEN 'ACTIVE'
        WHEN 'REOPENED' THEN 'ACTIVE'
        WHEN 'CLOSED' THEN 'CLOSED'
        WHEN 'TERMINATED' THEN 'TERMINATED'
    END;

    IF last_status IS DISTINCT FROM current_status
            OR (current_status = 'CLOSED' AND last_closed_reason IS DISTINCT FROM current_closed_reason) THEN
        RAISE EXCEPTION 'contract % is % but its last lifecycle event is %',
            NEW.id, current_status, COALESCE(last_event_type, '(none)')
            USING ERRCODE = 'check_violation';
    END IF;
    RETURN NULL;
END;
$$ LANGUAGE plpgsql;

CREATE CONSTRAINT TRIGGER trg_contract_lifecycle_matches_status
    AFTER UPDATE OF status ON contract
    DEFERRABLE INITIALLY DEFERRED
    FOR EACH ROW
    WHEN (OLD.status IS DISTINCT FROM NEW.status)
    EXECUTE FUNCTION check_contract_lifecycle_matches_status();
