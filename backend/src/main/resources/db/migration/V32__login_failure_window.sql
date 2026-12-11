-- =====================================================================================
-- Serfira Core — V32: count login failures in a window that opens at the first failure
-- -------------------------------------------------------------------------------------
-- Why: a source's login_failure counter never expired on its own. Failures left below the
-- threshold stayed counted until the source logged in or locked, so one wrong password
-- days later could lock at once. Failures now count in a fixed window that opens at the
-- first failure of a sequence (created_at); reaching the threshold inside it locks the
-- source until that window closes (locked_until = created_at + window). Once the window
-- has closed the row is expired: the next failure starts a new window at one.
--
-- Existing rows are deleted rather than backfilled: no row records when its sequence
-- began, and a counter restarting at zero costs nothing.
--
-- The cleanup job now deletes expired rows by created_at:
--   ... WHERE created_at <= cutoff AND (locked_until IS NULL OR locked_until <= now)
--       ORDER BY created_at, user_id, source_key LIMIT n
-- so the updated_at index from V31 is replaced by one on created_at. Forward-only.
-- =====================================================================================

DELETE FROM login_failure;

ALTER TABLE login_failure
    ADD COLUMN created_at TIMESTAMPTZ NOT NULL;

DROP INDEX idx_login_failure_updated_at;

CREATE INDEX idx_login_failure_created_at
    ON login_failure (created_at);
