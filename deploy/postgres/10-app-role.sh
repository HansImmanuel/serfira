#!/bin/sh
# Database init script for docker-compose.yml. The postgres image runs it once, when the database volume is
# first created, as the owner role (POSTGRES_USER) and before the application's first migration.
#
# It creates serfira_app, the login role the application connects as. Flyway keeps connecting as the owner
# role and its migrations grant serfira_app row access only: no table ownership, no TRUNCATE, no TRIGGER, so
# the application cannot switch off the database guarantees.
set -eu

: "${SERFIRA_APP_DB_PASSWORD:?SERFIRA_APP_DB_PASSWORD must be set}"

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
	-v app_password="$SERFIRA_APP_DB_PASSWORD" <<'SQL'
CREATE ROLE serfira_app LOGIN PASSWORD :'app_password';
SQL
