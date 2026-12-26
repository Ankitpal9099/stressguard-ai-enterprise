#!/bin/sh
# Start-up script of the StressGuard backend image. Plain POSIX sh (Alpine busybox). Runs as user 10001, never as root.
#
# It does two small things before it starts Java. Both are optional and off unless the matching variables are set,
# so a normal start with STRESSGUARD_DB_URL behaves exactly as without this script.
#
# 1. DATABASE URL FROM A CONNECTION STRING
#    Hosting platforms such as Render give a database as ONE string: postgresql://user:password@host:port/name.
#    The application wants a JDBC URL without credentials. When STRESSGUARD_DB_URL is empty and
#    STRESSGUARD_DB_CONNECTION_STRING is set, the URL is built from the host, port and name in that string.
#    The user and password inside the string are NOT used: they always come from STRESSGUARD_DB_OWNER_USER /
#    STRESSGUARD_DB_OWNER_PASSWORD and STRESSGUARD_DB_APP_USER / STRESSGUARD_DB_APP_PASSWORD.
#
# 2. THE RESTRICTED APPLICATION ROLE (STRESSGUARD_INIT_APP_ROLE=true)
#    The application must never connect as the database owner (the owner would be able to change data the
#    application may not). A managed database gives you only the owner login, so on such a platform the
#    restricted login role has to be created by someone. With STRESSGUARD_INIT_APP_ROLE=true this script
#    connects as the owner and, on every start:
#      - creates the role if it does not exist: no superuser, no CREATEDB, no CREATEROLE, no BYPASSRLS
#        (the same attributes as database/init/01_roles.sh for the local database);
#      - sets those attributes again and sets its password to STRESSGUARD_DB_APP_PASSWORD, so the role always
#        matches the environment.
#    The owner needs the CREATEROLE privilege for this. If it is refused, the script stops with the database's
#    message and Java is not started.
#    The password is read by psql from the environment (\getenv), so it is never on a command line, and
#    VERBOSITY is set to terse so that an error message cannot repeat the statement text.
set -eu

die() { echo "entrypoint: $*" >&2; exit 64; }
need() { eval "_v=\${$1:-}"; [ -n "$_v" ] || die "$1 must be set"; }

db_host=""; db_port="5432"; db_name=""
parse() { # $1 = text after "://", possibly with credentials and options: [user[:pw]@]host[:port]/name[?options]
  _p="${1##*@}"
  case "$_p" in */*) ;; *) die "cannot find the database name in the database address" ;; esac
  _hp="${_p%%/*}"
  db_name="${_p#*/}"; db_name="${db_name%%\?*}"
  db_host="${_hp%%:*}"
  case "$_hp" in *:*) db_port="${_hp#*:}" ;; esac
  [ -n "$db_host" ] && [ -n "$db_name" ] || die "cannot read host and database name from the database address"
}

if [ -n "${STRESSGUARD_DB_URL:-}" ]; then
  parse "${STRESSGUARD_DB_URL#*://}"
elif [ -n "${STRESSGUARD_DB_CONNECTION_STRING:-}" ]; then
  parse "${STRESSGUARD_DB_CONNECTION_STRING#*://}"
  STRESSGUARD_DB_URL="jdbc:postgresql://${db_host}:${db_port}/${db_name}"
  export STRESSGUARD_DB_URL
  echo "entrypoint: database URL built from the connection string (host ${db_host}, port ${db_port}, database ${db_name})"
fi

if [ "${STRESSGUARD_INIT_APP_ROLE:-false}" = "true" ]; then
  [ -n "$db_host" ] || die "STRESSGUARD_INIT_APP_ROLE=true needs STRESSGUARD_DB_URL or STRESSGUARD_DB_CONNECTION_STRING"
  need STRESSGUARD_DB_OWNER_USER
  need STRESSGUARD_DB_OWNER_PASSWORD
  need STRESSGUARD_DB_APP_PASSWORD
  STRESSGUARD_DB_APP_USER="${STRESSGUARD_DB_APP_USER:-stressguard_app}"
  export STRESSGUARD_DB_APP_USER
  echo "entrypoint: creating or refreshing the restricted database role '${STRESSGUARD_DB_APP_USER}'"
  PGHOST="$db_host" PGPORT="$db_port" PGDATABASE="$db_name" \
  PGUSER="$STRESSGUARD_DB_OWNER_USER" PGPASSWORD="$STRESSGUARD_DB_OWNER_PASSWORD" PGCONNECT_TIMEOUT=20 \
  psql -X -q -v ON_ERROR_STOP=1 <<'SQL'
\set VERBOSITY terse
\getenv app_user STRESSGUARD_DB_APP_USER
\getenv app_pw STRESSGUARD_DB_APP_PASSWORD
SELECT format('CREATE ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS', :'app_user')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'app_user') \gexec
SELECT format('ALTER ROLE %I WITH LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS PASSWORD %L', :'app_user', :'app_pw') \gexec
SQL
  echo "entrypoint: restricted database role is ready"
fi

# exec: Java becomes process 1 and receives SIGTERM, so Spring's graceful shutdown works.
exec java -XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -jar /app/app.jar "$@"
