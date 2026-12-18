-- Test container init script: the application's runtime role, with a login, as a deployment would create it
-- before the first migration. V34 grants it row access; Flyway itself runs as the container's owner role.
CREATE ROLE serfira_app LOGIN PASSWORD 'serfira_app_test';
