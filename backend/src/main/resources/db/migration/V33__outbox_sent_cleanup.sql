-- =====================================================================================
-- Serfira Core — V33: support the sent-outbox cleanup job
-- -------------------------------------------------------------------------------------
-- The publisher marks delivered events SENT and never deleted them, so outbox_events grew
-- with every business transition. The cleanup job deletes SENT rows whose sent_at lies
-- further in the past than a retention window, in bounded keyset pages:
--   ... WHERE status = 'SENT' AND sent_at < cutoff ORDER BY sent_at, id LIMIT n
--
-- idx_outbox_sent_at is partial on SENT rows: it serves the predicate and the page order
-- without indexing the PENDING/FAILED rows the publisher claims through
-- idx_outbox_status_created. Forward-only and additive.
-- =====================================================================================

CREATE INDEX idx_outbox_sent_at
    ON outbox_events (sent_at, id)
    WHERE status = 'SENT';
