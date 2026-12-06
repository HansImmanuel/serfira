-- T40: POST /api/v1/penalty-adjustments is keyed under an Idempotency-Key (ADR-017, ADR-019 addendum).
--
-- The idempotency_keys claim row is deleted by the T18 cleanup job once it expires. Without a durable
-- backstop the same key would then be free to record a SECOND adjustment. Each adjustment creates its own
-- row, so the key lives on that row with a unique index (the payment/settlement pattern); a void needed a
-- side table (T31) only because it creates no row of its own.
--
-- Rows written before T40 carried no key and stay NULL, so the index is partial. The V1 append-only trigger
-- (trg_penalty_adjustment_immutable) blocks row UPDATE/DELETE only, not this DDL, and no row is rewritten.
ALTER TABLE penalty_adjustment ADD COLUMN idempotency_key VARCHAR(80) NULL;

CREATE UNIQUE INDEX uq_penalty_adjustment_idempotency
    ON penalty_adjustment (idempotency_key)
    WHERE idempotency_key IS NOT NULL;
