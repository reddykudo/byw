-- Disposable CI only, after migrations and before payment tests.
CREATE DATABASE checkout_fixture TEMPLATE payment_db;
REVOKE ALL ON DATABASE checkout_fixture FROM PUBLIC;
GRANT CONNECT ON DATABASE checkout_fixture TO payment_runtime;
ALTER DATABASE checkout_fixture SET timezone = 'UTC';
