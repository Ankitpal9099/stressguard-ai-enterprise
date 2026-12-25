-- StressGuard AI Enterprise - tenant isolation in the database (Phase 3)
--
-- The application connects as the role ${app_role}. That role is NOT a superuser, does NOT own the tables and
-- does NOT have BYPASSRLS, so every query it runs is filtered by the policies below. FORCE ROW LEVEL SECURITY
-- makes even the table owner obey them (a misconfigured connection fails closed, it does not see everything).
--
-- The application tells the database who is asking with four per-connection settings (set by the connection
-- wrapper in com.stressguard.shared.tenant, never by request data):
--   app.org          the organisation of the signed-in person
--   app.platform     'on' only for a signed-in Super Admin
--   app.login_email  during login: the e-mail being looked up
--   app.lookup_hash  during token use: the SHA-256 of the refresh/activation token being looked up
-- When none is set, no policy matches and a query sees no rows (fail closed).

-- The role normally exists already (database/init creates it with a login and a password from the environment).
-- If it does not, create it without a login so the grants below work; an operator then gives it a login.
DO $$
BEGIN
    IF NOT EXISTS (SELECT FROM pg_roles WHERE rolname = '${app_role}') THEN
        CREATE ROLE ${app_role} NOLOGIN NOSUPERUSER NOBYPASSRLS NOCREATEDB NOCREATEROLE;
    END IF;
END
$$;

CREATE FUNCTION app_org() RETURNS uuid
    LANGUAGE sql STABLE AS
$$ SELECT NULLIF(current_setting('app.org', true), '')::uuid $$;

CREATE FUNCTION app_is_platform() RETURNS boolean
    LANGUAGE sql STABLE AS
$$ SELECT COALESCE(current_setting('app.platform', true), '') = 'on' $$;

CREATE FUNCTION app_login_email() RETURNS text
    LANGUAGE sql STABLE AS
$$ SELECT NULLIF(current_setting('app.login_email', true), '') $$;

CREATE FUNCTION app_lookup_hash() RETURNS text
    LANGUAGE sql STABLE AS
$$ SELECT NULLIF(current_setting('app.lookup_hash', true), '') $$;

-- ---------------------------------------------------------------- turn it on
ALTER TABLE organizations   ENABLE ROW LEVEL SECURITY;  ALTER TABLE organizations   FORCE ROW LEVEL SECURITY;
ALTER TABLE branches        ENABLE ROW LEVEL SECURITY;  ALTER TABLE branches        FORCE ROW LEVEL SECURITY;
ALTER TABLE departments     ENABLE ROW LEVEL SECURITY;  ALTER TABLE departments     FORCE ROW LEVEL SECURITY;
ALTER TABLE users           ENABLE ROW LEVEL SECURITY;  ALTER TABLE users           FORCE ROW LEVEL SECURITY;
ALTER TABLE refresh_tokens  ENABLE ROW LEVEL SECURITY;  ALTER TABLE refresh_tokens  FORCE ROW LEVEL SECURITY;
ALTER TABLE one_time_tokens ENABLE ROW LEVEL SECURITY;  ALTER TABLE one_time_tokens FORCE ROW LEVEL SECURITY;
ALTER TABLE audit_logs      ENABLE ROW LEVEL SECURITY;  ALTER TABLE audit_logs      FORCE ROW LEVEL SECURITY;

-- ---------------------------------------------------------------- policies
-- organisations: you see and change your own; a Super Admin can read and update every one
CREATE POLICY organizations_tenant ON organizations
    USING (id = app_org()) WITH CHECK (id = app_org());
CREATE POLICY organizations_platform_read ON organizations FOR SELECT
    USING (app_is_platform());
CREATE POLICY organizations_platform_update ON organizations FOR UPDATE
    USING (app_is_platform()) WITH CHECK (app_is_platform());

-- structure of the organisation: strictly your own, for everybody (a Super Admin included)
CREATE POLICY branches_tenant ON branches
    USING (org_id = app_org()) WITH CHECK (org_id = app_org());
CREATE POLICY departments_tenant ON departments
    USING (org_id = app_org()) WITH CHECK (org_id = app_org());

-- users: your own organisation, plus the login lookup (exactly one e-mail). A Super Admin gets NO extra
-- access to people: to stop a misbehaving person the platform suspends the whole organisation.
CREATE POLICY users_tenant ON users
    USING (org_id = app_org()) WITH CHECK (org_id = app_org());
CREATE POLICY users_login_lookup ON users FOR SELECT
    USING (email = app_login_email());

-- tokens: your own organisation; plus a lookup of exactly one token by its hash before anyone is signed in
CREATE POLICY refresh_tokens_tenant ON refresh_tokens
    USING (org_id = app_org()) WITH CHECK (org_id = app_org());
CREATE POLICY refresh_tokens_lookup ON refresh_tokens FOR SELECT
    USING (token_hash = app_lookup_hash());
CREATE POLICY one_time_tokens_tenant ON one_time_tokens
    USING (org_id = app_org()) WITH CHECK (org_id = app_org());
CREATE POLICY one_time_tokens_lookup ON one_time_tokens FOR SELECT
    USING (token_hash = app_lookup_hash());

-- audit log: read your own organisation (a Super Admin reads all); insert only; never change or delete
CREATE POLICY audit_logs_tenant_read ON audit_logs FOR SELECT
    USING (org_id = app_org());
CREATE POLICY audit_logs_platform_read ON audit_logs FOR SELECT
    USING (app_is_platform());
CREATE POLICY audit_logs_insert ON audit_logs FOR INSERT
    WITH CHECK (org_id IS NULL OR org_id = app_org() OR app_is_platform());

-- ---------------------------------------------------------------- privileges of the application role
-- Least privilege: no DELETE where we never delete, and no UPDATE on the columns that must never change
-- (ids, org_id, created_at). A bug that tries to move a row to another organisation is refused by the database.
GRANT USAGE ON SCHEMA public TO ${app_role};

GRANT SELECT ON roles, permissions, role_permissions TO ${app_role};

GRANT SELECT, INSERT ON organizations TO ${app_role};
GRANT UPDATE (name, status, version, updated_at) ON organizations TO ${app_role};

GRANT SELECT, INSERT, DELETE ON branches, departments TO ${app_role};
GRANT UPDATE (name, code, active, updated_at) ON branches TO ${app_role};
GRANT UPDATE (branch_id, name, active, updated_at) ON departments TO ${app_role};

GRANT SELECT, INSERT ON users TO ${app_role};
GRANT UPDATE (display_name, password_hash, role_code, status, branch_id, department_id, failed_login_count,
              locked_until, last_login_at, password_changed_at, version, updated_at) ON users TO ${app_role};

GRANT SELECT, INSERT ON refresh_tokens TO ${app_role};
GRANT UPDATE (used_at, revoked_at, replaced_by) ON refresh_tokens TO ${app_role};

GRANT SELECT, INSERT ON one_time_tokens TO ${app_role};
GRANT UPDATE (used_at) ON one_time_tokens TO ${app_role};

GRANT SELECT, INSERT ON audit_logs TO ${app_role};
