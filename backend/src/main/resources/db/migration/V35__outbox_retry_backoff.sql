-- =====================================================================================
-- Serfira Core — V35: back off failed outbox deliveries
-- -------------------------------------------------------------------------------------
-- The publisher retried a refused event on every tick (10 attempts at a five-second
-- cadence, about 50 seconds, then FAILED), so a sink outage longer than a minute failed
-- every event written during it. next_attempt_at holds when a PENDING row may be
-- claimed again after a failed attempt; the claim takes only rows whose time is due.
--
-- NULL means "due now": every existing row, every new row, and a FAILED row (the
-- publisher clears it there), so the manual re-drive
--   UPDATE outbox_events SET status = 'PENDING', retry_count = 0 WHERE ...
-- needs no change. Forward-only and additive; no index, the claim still walks
-- idx_outbox_status_created over the PENDING slice.
--
-- Rollout: a publisher built before this column does not read it and would retry a
-- backed-off row on its own five-second cadence. Stop the publisher on every old
-- instance (serfira.jobs.outbox-publisher.cron=-) and let any running tick finish
-- before the new version starts publishing.
-- =====================================================================================

ALTER TABLE outbox_events
    ADD COLUMN next_attempt_at TIMESTAMPTZ NULL;
