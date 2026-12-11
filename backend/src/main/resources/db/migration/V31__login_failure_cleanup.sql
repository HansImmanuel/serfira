-- =====================================================================================
-- Serfira Core — V31: support the login-failure cleanup job
-- -------------------------------------------------------------------------------------
-- A source's login_failure row was deleted only by a successful login from that source,
-- so rows from sources that never succeed stayed forever. The cleanup job deletes rows
-- whose last failure and any lock both lie further in the past than a retention window,
-- in bounded pages ordered by updated_at:
--   ... WHERE updated_at < cutoff AND (locked_until IS NULL OR locked_until < cutoff)
--       ORDER BY updated_at, user_id, source_key LIMIT n
--
-- idx_login_failure_updated_at serves the predicate's range and the page order, so a page
-- does not scan the whole table. Forward-only and additive.
-- =====================================================================================

CREATE INDEX idx_login_failure_updated_at
    ON login_failure (updated_at);
