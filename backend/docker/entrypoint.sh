#!/bin/sh
# Start-up script of the StressGuard backend image. Plain POSIX sh (Alpine busybox). Runs as user 10001, never as root.
#
# It does a few small things before it starts Java. All are optional and off unless the matching variables are set,
# so a normal start with STRESSGUARD_DB_URL behaves exactly as without this script.
#
# 1. DATABASE URL FROM A CONNECTION STRING
#    Hosting platforms such as Render give a database as ONE string: postgresql://user:password@host:port/name.
#    The application wants a JDBC URL without credentials. When STRESSGUARD_DB_URL is empty and
#    STRESSGUARD_DB_CONNECTION_STRING is set, the URL is built from the host, port and name in that string.
#    The user and password inside the string are NOT used (unless item 3 is switched on): they come from
#    STRESSGUARD_DB_OWNER_USER / STRESSGUARD_DB_OWNER_PASSWORD and STRESSGUARD_DB_APP_USER / STRESSGUARD_DB_APP_PASSWORD.
#
#    Some platforms (Vercel with a Neon database) hand the string over under THEIR OWN variable name and you cannot
#    copy one variable into another there. STRESSGUARD_DB_CONNECTION_STRING_VAR=NAME then says "read the connection
#    string from the variable called NAME" (for example DATABASE_URL_UNPOOLED). NAME must be a plain variable name.
#    Use an UNPOOLED (direct) connection: the schema migrations need a normal session, not a transaction pooler.
#
# 2. ENCRYPTED DATABASE CONNECTION (sslmode)
#    Managed databases such as Neon refuse a connection that is not encrypted. If the connection string has
#    ?sslmode=..., that mode is used for the JDBC URL and for the psql call below. STRESSGUARD_DB_SSLMODE overrides it.
#    Allowed: disable, allow, prefer, require, verify-ca, verify-full. Other options in the string (for example
#    channel_binding) are ignored. Note: with sslmode=require the traffic is encrypted but the server's certificate
#    is not checked against a trusted authority, so a man in the middle on the network path is not excluded.
#
# 3. OWNER LOGIN FROM THE CONNECTION STRING (STRESSGUARD_DB_OWNER_FROM_CONNECTION_STRING=true)
#    Needed when the platform gives only the string. The user and password in it become STRESSGUARD_DB_OWNER_USER and
#    STRESSGUARD_DB_OWNER_PASSWORD (the migrations run as this owner). A user or password written with %-escapes is
#    refused: set the two variables yourself in that case.
#
# 4. THE RESTRICTED APPLICATION ROLE (STRESSGUARD_INIT_APP_ROLE=true)
#    The application must never connect as the database owner (the owner would be able to change data the
#    application may not). A managed database gives you only the owner login, so on such a platform the
#    restricted login role has to be created by someone. With STRESSGUARD_INIT_APP_ROLE=true this script
#    connects as the owner and, on every start:
#      - creates the role if it does not exist: no superuser, no CREATEDB, no CREATEROLE, no BYPASSRLS
#        (the same attributes as database/init/01_roles.sh for the local database). Safe when several copies of
#        the application start at the same moment;
#      - sets its login and its password to STRESSGUARD_DB_APP_PASSWORD, so the password always matches the
#        environment. It does not repeat the "NO..." attributes in this step: a managed database such as Neon only
#        lets the owner change attributes the owner holds itself, and refuses the statement otherwise;
#      - then CHECKS the role: if it has superuser, CREATEDB, CREATEROLE, BYPASSRLS or REPLICATION (for example it
#        was made by hand earlier) the script stops and Java is not started.
#    The owner needs the CREATEROLE privilege for this. If the database refuses, the script tries up to 3 times,
#    then stops with the database's message (exit code of psql) and Java is not started.
#    The password is read by psql from the environment (\getenv), so it is never on a command line, and
#    VERBOSITY is set to terse so that an error message cannot repeat the statement text.
set -eu

die() { echo "entrypoint: $*" >&2; exit 64; }
need() { eval "_v=\${$1:-}"; [ -n "$_v" ] || die "$1 must be set"; }

db_host=""; db_port="5432"; db_name=""; db_sslmode=""; db_user=""; db_pw=""
parse() { # $1 = text after "://", possibly with credentials and options: [user[:pw]@]host[:port]/name[?options]
  _all="$1"
  _p="${_all##*@}"
  case "$_p" in */*) ;; *) die "cannot find the database name in the database address" ;; esac
  _hp="${_p%%/*}"
  _rest="${_p#*/}"
  db_name="${_rest%%\?*}"
  db_host="${_hp%%:*}"
  case "$_hp" in *:*) db_port="${_hp#*:}" ;; esac
  [ -n "$db_host" ] && [ -n "$db_name" ] || die "cannot read host and database name from the database address"
  # options after "?": only sslmode is read
  case "$_rest" in *\?*) _q="${_rest#*\?}" ;; *) _q="" ;; esac
  db_sslmode=""
  _old_ifs="$IFS"; IFS='&'
  set -f   # no file-name expansion of the words below
  for _kv in $_q; do
    case "$_kv" in sslmode=*) db_sslmode="${_kv#sslmode=}" ;; esac
  done
  set +f
  IFS="$_old_ifs"
  # credentials: the text before the last "@" (empty when there is none)
  case "$_all" in *@*) _cred="${_all%@*}" ;; *) _cred="" ;; esac
  db_user="${_cred%%:*}"
  case "$_cred" in *:*) db_pw="${_cred#*:}" ;; *) db_pw="" ;; esac
}

# Where does the connection string come from? (empty when the platform gives a JDBC URL or nothing)
conn="${STRESSGUARD_DB_CONNECTION_STRING:-}"
if [ -z "$conn" ] && [ -n "${STRESSGUARD_DB_CONNECTION_STRING_VAR:-}" ]; then
  case "$STRESSGUARD_DB_CONNECTION_STRING_VAR" in
    *[!A-Za-z0-9_]*|[0-9]*) die "STRESSGUARD_DB_CONNECTION_STRING_VAR must be the NAME of an environment variable (letters, digits, _)" ;;
  esac
  eval "conn=\${${STRESSGUARD_DB_CONNECTION_STRING_VAR}:-}"
  [ -n "$conn" ] || die "the variable ${STRESSGUARD_DB_CONNECTION_STRING_VAR} (named in STRESSGUARD_DB_CONNECTION_STRING_VAR) is empty or not set"
fi

if [ -n "${STRESSGUARD_DB_URL:-}" ]; then
  parse "${STRESSGUARD_DB_URL#*://}"
elif [ -n "$conn" ]; then
  parse "${conn#*://}"
fi

sslmode="${STRESSGUARD_DB_SSLMODE:-$db_sslmode}"
case "$sslmode" in
  ""|disable|allow|prefer|require|verify-ca|verify-full) ;;
  *) die "sslmode '${sslmode}' is not one of: disable, allow, prefer, require, verify-ca, verify-full" ;;
esac

if [ -z "${STRESSGUARD_DB_URL:-}" ] && [ -n "$conn" ]; then
  STRESSGUARD_DB_URL="jdbc:postgresql://${db_host}:${db_port}/${db_name}"
  [ -z "$sslmode" ] || STRESSGUARD_DB_URL="${STRESSGUARD_DB_URL}?sslmode=${sslmode}"
  export STRESSGUARD_DB_URL
  echo "entrypoint: database URL built from the connection string (host ${db_host}, port ${db_port}, database ${db_name}, sslmode ${sslmode:-not set})"
fi

if [ "${STRESSGUARD_DB_OWNER_FROM_CONNECTION_STRING:-false}" = "true" ]; then
  [ -n "$conn" ] || die "STRESSGUARD_DB_OWNER_FROM_CONNECTION_STRING=true needs STRESSGUARD_DB_CONNECTION_STRING or STRESSGUARD_DB_CONNECTION_STRING_VAR"
  [ -n "$db_user" ] && [ -n "$db_pw" ] || die "the connection string has no user and password"
  case "$db_user$db_pw" in
    *%*) die "the user or password in the connection string uses %-escapes: set STRESSGUARD_DB_OWNER_USER and STRESSGUARD_DB_OWNER_PASSWORD instead" ;;
  esac
  STRESSGUARD_DB_OWNER_USER="$db_user"
  STRESSGUARD_DB_OWNER_PASSWORD="$db_pw"
  export STRESSGUARD_DB_OWNER_USER STRESSGUARD_DB_OWNER_PASSWORD
  echo "entrypoint: owner login taken from the connection string (user ${db_user})"
fi

if [ "${STRESSGUARD_INIT_APP_ROLE:-false}" = "true" ]; then
  [ -n "$db_host" ] || die "STRESSGUARD_INIT_APP_ROLE=true needs STRESSGUARD_DB_URL or STRESSGUARD_DB_CONNECTION_STRING"
  need STRESSGUARD_DB_OWNER_USER
  need STRESSGUARD_DB_OWNER_PASSWORD
  need STRESSGUARD_DB_APP_PASSWORD
  STRESSGUARD_DB_APP_USER="${STRESSGUARD_DB_APP_USER:-stressguard_app}"
  export STRESSGUARD_DB_APP_USER
  echo "entrypoint: creating or refreshing the restricted database role '${STRESSGUARD_DB_APP_USER}'"
  init_role() {
    PGHOST="$db_host" PGPORT="$db_port" PGDATABASE="$db_name" PGSSLMODE="${sslmode:-prefer}" \
    PGUSER="$STRESSGUARD_DB_OWNER_USER" PGPASSWORD="$STRESSGUARD_DB_OWNER_PASSWORD" PGCONNECT_TIMEOUT=20 \
    psql -X -q -v ON_ERROR_STOP=1 <<'SQL'
\set VERBOSITY terse
\getenv app_user STRESSGUARD_DB_APP_USER
\getenv app_pw STRESSGUARD_DB_APP_PASSWORD
-- 1. Create the role with no extra rights. Several copies of the application can start at the same moment on a
--    platform that scales out: the copy that loses the race gets "already exists", which is fine.
SELECT format('DO $do$ BEGIN CREATE ROLE %I LOGIN NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS; EXCEPTION WHEN duplicate_object OR unique_violation THEN NULL; END $do$', :'app_user')
WHERE NOT EXISTS (SELECT FROM pg_roles WHERE rolname = :'app_user') \gexec
-- 2. Set only the login and the password. The "NO..." attributes are NOT repeated here: a managed database's owner
--    (for example Neon's) may not change attributes it does not hold itself (BYPASSRLS, REPLICATION), and the
--    database then refuses the whole statement with "permission denied to alter role".
SELECT format('ALTER ROLE %I WITH LOGIN PASSWORD %L', :'app_user', :'app_pw') \gexec
-- 3. Check instead of assume: if the role has any extra right (for example it was made by hand earlier), stop.
SELECT 'DO $do$ BEGIN RAISE EXCEPTION ''the restricted role has more privileges than allowed (superuser, CREATEDB, CREATEROLE, BYPASSRLS or REPLICATION): remove them or use another role name''; END $do$'
FROM pg_roles WHERE rolname = :'app_user' AND (rolsuper OR rolcreatedb OR rolcreaterole OR rolbypassrls OR rolreplication) \gexec
SQL
  }
  # Try up to 3 times: a database that sleeps (scale to zero) or two copies changing the same role at once can fail once.
  _try=1
  while :; do
    _rc=0
    init_role || _rc=$?
    [ "$_rc" -eq 0 ] && break
    [ "$_try" -lt 3 ] || { echo "entrypoint: the restricted role could not be set up (psql exit code ${_rc})" >&2; exit "$_rc"; }
    echo "entrypoint: role setup failed (try ${_try} of 3), trying again in 3 seconds" >&2
    _try=$((_try + 1))
    sleep 3
  done
  echo "entrypoint: restricted database role is ready"
fi

# exec: Java becomes process 1 and receives SIGTERM, so Spring's graceful shutdown works.
exec java -XX:MaxRAMPercentage=75 -XX:+ExitOnOutOfMemoryError -jar /app/app.jar "$@"
