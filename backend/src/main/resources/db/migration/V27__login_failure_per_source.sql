-- =====================================================================================
-- Serfira Core — V27: brute-force lockout per account AND client source (T47)
-- -------------------------------------------------------------------------------------
-- Source of truth: ADR-022 D12 addendum (T47), ADR-023 D8 addendum (T47).
--
-- Why: the T21b lockout counted failures on the account alone (app_user.failed_login_attempts /
-- locked_until). POST /api/v1/auth/login is anonymous, so anyone who knew a username could keep that
-- account locked with five wrong passwords per window, refusing its owner even with the right
-- password. The counter and the lock now live per (account, source): a source's failures lock that
-- source out of the account, never another source. The source is the request's remote address
-- (the socket peer unless a deployment configures a trusted proxy).
--
-- The account-wide columns are dropped, not migrated: any lock they hold would be account-wide, which
-- is exactly the behaviour removed here, and a counter in progress restarting at zero costs nothing.
-- Rows are deleted with their user (ON DELETE CASCADE): lock state has no meaning without the account.
-- =====================================================================================

CREATE TABLE login_failure (
    user_id         UUID         NOT NULL REFERENCES app_user (id) ON DELETE CASCADE,
    source_key      VARCHAR(64)  NOT NULL,
    failed_attempts INTEGER      NOT NULL DEFAULT 0,
    locked_until    TIMESTAMPTZ  NULL,
    updated_at      TIMESTAMPTZ  NOT NULL,
    CONSTRAINT pk_login_failure PRIMARY KEY (user_id, source_key),
    CONSTRAINT ck_login_failure_attempts CHECK (failed_attempts >= 0)
);

ALTER TABLE app_user
    DROP COLUMN failed_login_attempts,
    DROP COLUMN locked_until;
