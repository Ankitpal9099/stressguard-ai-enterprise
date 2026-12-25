-- Runs once when the test PostgreSQL container starts (as its superuser).
-- It creates the restricted application role exactly as production does: no superuser, no BYPASSRLS,
-- not the owner of any table. The password is a throw-away test value that only exists inside the container.
CREATE ROLE stressguard_app LOGIN PASSWORD 'app_test_only_pw' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
