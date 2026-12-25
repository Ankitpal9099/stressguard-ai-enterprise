#!/bin/sh
# Runs ONCE, when the local development database is created for the first time (docker-entrypoint-initdb.d).
#
# Creates the restricted login role the application uses at run time. It is a shell script (not a .sql file)
# because a plain .sql file cannot read the password from the environment.
#
# The role is created WITHOUT superuser, without CREATEDB/CREATEROLE and without BYPASSRLS. The Flyway migration
# V2 then gives it exactly the table privileges it needs and turns on Row-Level Security for every tenant table.
# If it did own the tables or bypass RLS, tenant isolation in the database would not work.

psql -v ON_ERROR_STOP=1 --username "$POSTGRES_USER" --dbname "$POSTGRES_DB" \
     -v app_user="$STRESSGUARD_DB_APP_USER" -v app_password="$STRESSGUARD_DB_APP_PASSWORD" <<'SQL'
SELECT format('CREATE ROLE %I LOGIN PASSWORD %L NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS',
              :'app_user', :'app_password')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'app_user') \gexec
SQL
