-- Run once during initialization of an empty PostgreSQL cluster.
\set ON_ERROR_STOP on

\getenv migration_password CONTRIBUTOR_MIGRATION_PASSWORD
\getenv runtime_password CONTRIBUTOR_DB_PASSWORD
CREATE ROLE contributor_migration LOGIN PASSWORD :'migration_password';
CREATE ROLE contributor_runtime LOGIN PASSWORD :'runtime_password';
CREATE DATABASE contributor_db;
REVOKE ALL ON DATABASE contributor_db FROM PUBLIC;
GRANT CONNECT ON DATABASE contributor_db TO contributor_migration, contributor_runtime;
\connect contributor_db
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO contributor_migration;
GRANT USAGE ON SCHEMA public TO contributor_runtime;
ALTER DEFAULT PRIVILEGES FOR ROLE contributor_migration REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC;
ALTER DATABASE contributor_db SET timezone = 'UTC';
-- A failed CHECK can include an entire readable row in the server log.
ALTER ROLE contributor_runtime IN DATABASE contributor_db SET log_error_verbosity = 'terse';
ALTER ROLE contributor_runtime IN DATABASE contributor_db SET log_parameter_max_length_on_error = 0;
ALTER ROLE contributor_runtime IN DATABASE contributor_db SET log_parameter_max_length = 0;

\getenv migration_password ORDER_MIGRATION_PASSWORD
\getenv runtime_password ORDER_DB_PASSWORD
CREATE ROLE order_migration LOGIN PASSWORD :'migration_password';
CREATE ROLE order_runtime LOGIN PASSWORD :'runtime_password';
CREATE DATABASE order_db;
REVOKE ALL ON DATABASE order_db FROM PUBLIC;
GRANT CONNECT ON DATABASE order_db TO order_migration, order_runtime;
\connect order_db
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO order_migration;
GRANT USAGE ON SCHEMA public TO order_runtime;
ALTER DEFAULT PRIVILEGES FOR ROLE order_migration REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC;
ALTER DATABASE order_db SET timezone = 'UTC';

\getenv migration_password PAYMENT_MIGRATION_PASSWORD
\getenv runtime_password PAYMENT_DB_PASSWORD
CREATE ROLE payment_migration LOGIN PASSWORD :'migration_password';
CREATE ROLE payment_runtime LOGIN PASSWORD :'runtime_password';
CREATE DATABASE payment_db;
REVOKE ALL ON DATABASE payment_db FROM PUBLIC;
GRANT CONNECT ON DATABASE payment_db TO payment_migration, payment_runtime;
\connect payment_db
REVOKE ALL ON SCHEMA public FROM PUBLIC;
GRANT USAGE, CREATE ON SCHEMA public TO payment_migration;
GRANT USAGE ON SCHEMA public TO payment_runtime;
ALTER DEFAULT PRIVILEGES FOR ROLE payment_migration REVOKE EXECUTE ON FUNCTIONS FROM PUBLIC;
ALTER DATABASE payment_db SET timezone = 'UTC';
