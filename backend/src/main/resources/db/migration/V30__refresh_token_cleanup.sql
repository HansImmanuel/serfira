-- =====================================================================================
-- Serfira Core — V30: support the refresh-token cleanup job
-- -------------------------------------------------------------------------------------
-- Every refresh inserts a refresh_token row and expired rows were never removed. The cleanup
-- job deletes rows whose expiry lies further in the past than a retention window, in bounded
-- keyset pages:
--   DELETE ... WHERE id IN (SELECT id FROM refresh_token WHERE expires_at < cutoff
--                           ORDER BY expires_at, id LIMIT n)
--
-- 1. idx_refresh_token_expires_at serves both the predicate and the (expires_at, id) order, so
--    a page does not scan the whole table.
-- 2. idx_refresh_token_replaced_by_id: replaced_by_id references refresh_token(id), so every
--    deleted row makes PostgreSQL look for rows that still point at it. Without an index that
--    check is a sequential scan per deleted row.
-- 3. The replaced_by_id foreign key becomes ON DELETE SET NULL. A replacement normally expires
--    after the row it replaced, but not if the token lifetime is shortened between the two
--    issues; then the replacement is deleted first and the older, still-kept row must not block
--    it. That row only loses the link, which matters to nothing once the replacement is gone.
--
-- Forward-only and additive apart from the foreign key's delete rule.
-- =====================================================================================

CREATE INDEX idx_refresh_token_expires_at
    ON refresh_token (expires_at);

CREATE INDEX idx_refresh_token_replaced_by_id
    ON refresh_token (replaced_by_id);

ALTER TABLE refresh_token
    DROP CONSTRAINT refresh_token_replaced_by_id_fkey;

ALTER TABLE refresh_token
    ADD CONSTRAINT refresh_token_replaced_by_id_fkey
        FOREIGN KEY (replaced_by_id) REFERENCES refresh_token (id) ON DELETE SET NULL;
