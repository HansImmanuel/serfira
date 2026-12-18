-- The application's runtime role. The append-only and balancing guarantees live in triggers and constraints,
-- so the role the application connects as must not be able to switch them off:
--   * it owns no table, so it cannot ALTER TABLE ... DISABLE TRIGGER, drop a trigger or a constraint;
--   * it is not granted TRUNCATE, which removes rows without firing row-level triggers;
--   * it is not granted TRIGGER, so it cannot create triggers of its own on these tables.
-- It reads and writes rows, and nothing else. Migrations keep running as the role that runs Flyway and
-- owns the schema.
--
-- Logging in is a deployment concern. A deployment either creates serfira_app itself WITH LOGIN and a
-- password before the first migration (docker-compose.yml does this in its database init script), or
-- creates its own login role and grants it membership in serfira_app. When the role does not exist yet it
-- is created here without LOGIN, so the grants below always have a grantee.
DO $$
BEGIN
	IF NOT EXISTS (SELECT 1 FROM pg_roles WHERE rolname = 'serfira_app') THEN
		CREATE ROLE serfira_app NOLOGIN;
	END IF;
END
$$;

DO $$
BEGIN
	EXECUTE format('GRANT CONNECT ON DATABASE %I TO serfira_app', current_database());
END
$$;

GRANT USAGE ON SCHEMA public TO serfira_app;
GRANT SELECT, INSERT, UPDATE, DELETE ON ALL TABLES IN SCHEMA public TO serfira_app;
GRANT USAGE, SELECT ON ALL SEQUENCES IN SCHEMA public TO serfira_app;

-- Flyway's own history is not application data.
REVOKE ALL ON TABLE "${flyway:defaultSchema}"."${flyway:table}" FROM serfira_app;

-- Tables and sequences that later migrations create get the same row-level grants, and no more.
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT SELECT, INSERT, UPDATE, DELETE ON TABLES TO serfira_app;
ALTER DEFAULT PRIVILEGES IN SCHEMA public GRANT USAGE, SELECT ON SEQUENCES TO serfira_app;
