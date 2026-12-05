-- =====================================================================================
-- Serfira Core — V26: every credit application records the component it resolved (T46)
-- -------------------------------------------------------------------------------------
-- Source of truth:
--   * ADR-019 addendum (T46): credit-paid penalty is penalty already paid, so the effective penalty
--     is gross − adjustments − payment-paid − credit-paid,
--   * ADR-009 note (T46): the payment engine's headroom and capacity count credit-funded resolution,
--     so an allocation it accepts cannot fail at COMMIT,
--   * 03_DOMAIN_MODEL.md §3 invariants 3 (per-installment component caps) and 9 (effective
--     penalty >= 0), V23 (current definitions of both cap functions).
--
-- Why: a credit application (T14) resolves receivable with the PENALTY → INTEREST → PRINCIPAL
-- waterfall and posts that split to the ledger (CREDIT_APPLICATION: Cr PIUTANG_DENDA/BUNGA/POKOK),
-- but stored only the lumped amount per installment. Every per-component reader (effective penalty,
-- waiver cap, payment headroom, write-off and settlement splits) therefore treated credit-funded
-- penalty, interest and principal as still unpaid.
--
-- Steps, in one transaction:
--   1. Add the nullable column.
--   2. Backfill: per installment, replay its applications in (applied_at, id) order against what POSTED
--      payments left of each component (penalty net of adjustments). A row that spans components is
--      split into one row per component (same credit, installment, applied_at and audit columns; the
--      amounts sum to the original). Nothing references contract_credit_application.id.
--   3. Reconcile: per contract and component, the rows must equal the net CREDIT_APPLICATION journal
--      credit on the matching PIUTANG_* account; any difference aborts the migration (the ledger is
--      the record of what each application resolved, so a mismatch means the replay is wrong for that
--      contract and must be resolved by hand, not guessed).
--   4. NOT NULL + CHECK, an index for the per-installment component read.
--   5. Both cap functions subtract credit-funded amounts (same DEFERRABLE triggers, replaced in place).
--
-- The V14 credit cap trigger is DEFERRABLE INITIALLY DEFERRED; it is made IMMEDIATE for this
-- transaction because ALTER TABLE refuses a table with pending deferred trigger events.
-- =====================================================================================

SET CONSTRAINTS ALL IMMEDIATE;

ALTER TABLE contract_credit_application ADD COLUMN component VARCHAR(16);

DO $$
DECLARE
    inst       RECORD;
    app        RECORD;
    pen_rem    NUMERIC(19,2);
    int_rem    NUMERIC(19,2);
    pri_rem    NUMERIC(19,2);
    take_pen   NUMERIC(19,2);
    take_int   NUMERIC(19,2);
    take_pri   NUMERIC(19,2);
    kept       BOOLEAN;
BEGIN
    FOR inst IN
        SELECT i.id, i.principal_amount, i.recognized_interest_amount, i.penalty_amount
          FROM installment i
         WHERE EXISTS (SELECT 1 FROM contract_credit_application a WHERE a.installment_id = i.id)
    LOOP
        SELECT GREATEST(0,
                   inst.penalty_amount
                   - COALESCE((SELECT SUM(amount) FROM penalty_adjustment WHERE installment_id = inst.id), 0)
                   - COALESCE(SUM(pa.amount) FILTER (WHERE pa.allocation_type = 'PENALTY'), 0)),
               GREATEST(0, inst.recognized_interest_amount
                   - COALESCE(SUM(pa.amount) FILTER (WHERE pa.allocation_type = 'INTEREST'), 0)),
               GREATEST(0, inst.principal_amount
                   - COALESCE(SUM(pa.amount) FILTER (WHERE pa.allocation_type = 'PRINCIPAL'), 0))
          INTO pen_rem, int_rem, pri_rem
          FROM payment_allocation pa
          JOIN payment p ON p.id = pa.payment_id
         WHERE pa.installment_id = inst.id
           AND p.status = 'POSTED';

        FOR app IN
            SELECT * FROM contract_credit_application
             WHERE installment_id = inst.id
             ORDER BY applied_at, id
        LOOP
            take_pen := LEAST(app.amount, pen_rem);
            take_int := LEAST(app.amount - take_pen, int_rem);
            take_pri := app.amount - take_pen - take_int;  -- anything beyond principal shows up in step 3
            pen_rem := pen_rem - take_pen;
            int_rem := int_rem - take_int;
            pri_rem := pri_rem - take_pri;

            kept := FALSE;
            IF take_pen > 0 THEN
                UPDATE contract_credit_application SET component = 'PENALTY', amount = take_pen WHERE id = app.id;
                kept := TRUE;
            END IF;
            IF take_int > 0 THEN
                IF kept THEN
                    INSERT INTO contract_credit_application
                        (credit_id, installment_id, component, amount, applied_at,
                         created_at, created_by, updated_at, updated_by)
                    VALUES (app.credit_id, app.installment_id, 'INTEREST', take_int, app.applied_at,
                            app.created_at, app.created_by, app.updated_at, app.updated_by);
                ELSE
                    UPDATE contract_credit_application SET component = 'INTEREST', amount = take_int WHERE id = app.id;
                    kept := TRUE;
                END IF;
            END IF;
            IF take_pri > 0 THEN
                IF kept THEN
                    INSERT INTO contract_credit_application
                        (credit_id, installment_id, component, amount, applied_at,
                         created_at, created_by, updated_at, updated_by)
                    VALUES (app.credit_id, app.installment_id, 'PRINCIPAL', take_pri, app.applied_at,
                            app.created_at, app.created_by, app.updated_at, app.updated_by);
                ELSE
                    UPDATE contract_credit_application SET component = 'PRINCIPAL', amount = take_pri WHERE id = app.id;
                END IF;
            END IF;
        END LOOP;
    END LOOP;
END;
$$;

DO $$
DECLARE
    mismatch RECORD;
BEGIN
    WITH stored AS (
        SELECT c.contract_id, a.component, SUM(a.amount) AS amount
          FROM contract_credit_application a
          JOIN contract_credit c ON c.id = a.credit_id
         GROUP BY c.contract_id, a.component
    ), journaled AS (
        SELECT jl.contract_id,
               CASE jl.account_code
                   WHEN 'PIUTANG_DENDA' THEN 'PENALTY'
                   WHEN 'PIUTANG_BUNGA' THEN 'INTEREST'
                   ELSE 'PRINCIPAL'
               END AS component,
               SUM(jl.credit - jl.debit) AS amount
          FROM journal_line jl
          JOIN journal_entry je ON je.id = jl.journal_entry_id
         WHERE je.ref_type = 'CREDIT_APPLICATION'
           AND jl.account_code IN ('PIUTANG_DENDA', 'PIUTANG_BUNGA', 'PIUTANG_POKOK')
         GROUP BY jl.contract_id, 2
    )
    SELECT COALESCE(s.contract_id, j.contract_id) AS contract_id,
           COALESCE(s.component, j.component) AS component,
           COALESCE(s.amount, 0) AS stored,
           COALESCE(j.amount, 0) AS journaled
      INTO mismatch
      FROM stored s
      FULL OUTER JOIN journaled j ON j.contract_id = s.contract_id AND j.component = s.component
     WHERE COALESCE(s.amount, 0) <> COALESCE(j.amount, 0)
     LIMIT 1;

    IF FOUND THEN
        RAISE EXCEPTION 'V26 backfill: contract % % credit applications % do not match the CREDIT_APPLICATION journal %',
            mismatch.contract_id, mismatch.component, mismatch.stored, mismatch.journaled;
    END IF;
END;
$$;

ALTER TABLE contract_credit_application
    ALTER COLUMN component SET NOT NULL,
    ADD CONSTRAINT ck_contract_credit_application_component
        CHECK (component IN ('PENALTY', 'INTEREST', 'PRINCIPAL'));

CREATE INDEX idx_contract_credit_application_installment
    ON contract_credit_application (installment_id, component);

-- Per-installment component caps (DM §3 invariant 3): POSTED payment allocations plus credit-funded
-- amounts of the same component must stay within the component (penalty net of adjustments).
CREATE OR REPLACE FUNCTION assert_payment_allocation_component_caps() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    inst_id             UUID;
    principal_cap       NUMERIC(19,2);
    interest_cap        NUMERIC(19,2);
    penalty_cap         NUMERIC(19,2);
    allocated_principal NUMERIC(19,2);
    allocated_interest  NUMERIC(19,2);
    allocated_penalty   NUMERIC(19,2);
    credit_principal    NUMERIC(19,2);
    credit_interest     NUMERIC(19,2);
    credit_penalty      NUMERIC(19,2);
    adjustments         NUMERIC(19,2);
BEGIN
    inst_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.installment_id ELSE NEW.installment_id END;

    IF inst_id IS NULL THEN
        RETURN NULL;
    END IF;

    SELECT principal_amount, recognized_interest_amount, penalty_amount
      INTO principal_cap, interest_cap, penalty_cap
      FROM installment
     WHERE id = inst_id;

    SELECT
        COALESCE(SUM(pa.amount) FILTER (WHERE pa.allocation_type = 'PRINCIPAL'), 0),
        COALESCE(SUM(pa.amount) FILTER (WHERE pa.allocation_type = 'INTEREST'), 0),
        COALESCE(SUM(pa.amount) FILTER (WHERE pa.allocation_type = 'PENALTY'), 0)
      INTO allocated_principal, allocated_interest, allocated_penalty
      FROM payment_allocation pa
      JOIN payment p ON p.id = pa.payment_id
     WHERE pa.installment_id = inst_id
       AND p.status = 'POSTED';

    SELECT
        COALESCE(SUM(amount) FILTER (WHERE component = 'PRINCIPAL'), 0),
        COALESCE(SUM(amount) FILTER (WHERE component = 'INTEREST'), 0),
        COALESCE(SUM(amount) FILTER (WHERE component = 'PENALTY'), 0)
      INTO credit_principal, credit_interest, credit_penalty
      FROM contract_credit_application
     WHERE installment_id = inst_id;

    SELECT COALESCE(SUM(amount), 0) INTO adjustments
      FROM penalty_adjustment
     WHERE installment_id = inst_id;

    IF allocated_principal + credit_principal > principal_cap THEN
        RAISE EXCEPTION 'installment % principal allocations % plus credit % exceed principal %',
            inst_id, allocated_principal, credit_principal, principal_cap;
    END IF;
    IF allocated_interest + credit_interest > interest_cap THEN
        RAISE EXCEPTION 'installment % interest allocations % plus credit % exceed recognized interest %',
            inst_id, allocated_interest, credit_interest, interest_cap;
    END IF;
    IF allocated_penalty + credit_penalty > penalty_cap - adjustments THEN
        RAISE EXCEPTION 'installment % penalty allocations % plus credit % exceed effective penalty %',
            inst_id, allocated_penalty, credit_penalty, penalty_cap - adjustments;
    END IF;
    RETURN NULL;
END;
$$;

-- Penalty-adjustment / waiver cap (ADR-019 formula, DM §3 invariant 9): penalty already paid now
-- includes penalty a credit application paid.
CREATE OR REPLACE FUNCTION assert_penalty_adjustment_cap() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    inst_id        UUID;
    gross          NUMERIC(19,2);
    adjusted       NUMERIC(19,2);
    paid_penalty   NUMERIC(19,2);
    credit_penalty NUMERIC(19,2);
    remaining      NUMERIC(19,2);
BEGIN
    inst_id := CASE WHEN TG_OP = 'DELETE' THEN OLD.installment_id ELSE NEW.installment_id END;

    SELECT penalty_amount INTO gross
      FROM installment
     WHERE id = inst_id;

    IF NOT FOUND THEN
        RETURN NULL;  -- installment row gone; nothing to validate against
    END IF;

    SELECT COALESCE(SUM(amount), 0) INTO adjusted
      FROM penalty_adjustment
     WHERE installment_id = inst_id;

    SELECT COALESCE(SUM(pa.amount) FILTER (WHERE pa.allocation_type = 'PENALTY'), 0)
      INTO paid_penalty
      FROM payment_allocation pa
      JOIN payment p ON p.id = pa.payment_id
     WHERE pa.installment_id = inst_id
       AND p.status = 'POSTED';

    SELECT COALESCE(SUM(amount), 0) INTO credit_penalty
      FROM contract_credit_application
     WHERE installment_id = inst_id
       AND component = 'PENALTY';

    remaining := gross - paid_penalty - credit_penalty;

    IF adjusted > remaining THEN
        RAISE EXCEPTION 'installment % penalty adjustments % exceed remaining penalty % (gross % − paid penalty % − credit-paid penalty %); effective would be negative',
            inst_id, adjusted, remaining, gross, paid_penalty, credit_penalty;
    END IF;
    RETURN NULL;
END;
$$;
