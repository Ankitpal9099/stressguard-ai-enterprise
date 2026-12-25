-- StressGuard AI Enterprise - core schema (Phase 3)
--
-- Rules for every table in this file:
--   * uuid primary keys, timestamptz for time
--   * every tenant table has org_id NOT NULL (the tenant = the organisation)
--   * links between tenant tables are COMPOSITE foreign keys (id, org_id), so the database itself refuses
--     a branch, department or user that points at another organisation's row
-- Row-Level Security is added in V2, reference data in V3.

-- ---------------------------------------------------------------- reference data (not tenant data)
CREATE TABLE roles (
    code        varchar(32)  PRIMARY KEY,
    description varchar(200) NOT NULL
);

CREATE TABLE permissions (
    code        varchar(48)  PRIMARY KEY,
    description varchar(200) NOT NULL
);

CREATE TABLE role_permissions (
    role_code       varchar(32) NOT NULL REFERENCES roles (code),
    permission_code varchar(48) NOT NULL REFERENCES permissions (code),
    PRIMARY KEY (role_code, permission_code)
);

-- ---------------------------------------------------------------- organisations (tenants)
-- PLATFORM = the operator of the service (Super Admins live here), COMPANY = a customer organisation,
-- PERSONAL = the private space of an individual user. Giving every person a tenant keeps one uniform rule.
CREATE TABLE organizations (
    id         uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    name       varchar(200) NOT NULL,
    slug       varchar(90)  NOT NULL,
    type       varchar(16)  NOT NULL,
    status     varchar(16)  NOT NULL DEFAULT 'ACTIVE',
    version    bigint       NOT NULL DEFAULT 0,
    created_at timestamptz  NOT NULL DEFAULT now(),
    updated_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT organizations_slug_key UNIQUE (slug),
    CONSTRAINT organizations_type_chk CHECK (type IN ('PLATFORM', 'COMPANY', 'PERSONAL')),
    CONSTRAINT organizations_status_chk CHECK (status IN ('ACTIVE', 'SUSPENDED'))
);

CREATE TABLE branches (
    id         uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    org_id     uuid         NOT NULL REFERENCES organizations (id),
    name       varchar(120) NOT NULL,
    code       varchar(32),
    active     boolean      NOT NULL DEFAULT true,
    created_at timestamptz  NOT NULL DEFAULT now(),
    updated_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT branches_id_org_key UNIQUE (id, org_id)
);
CREATE UNIQUE INDEX branches_org_name_key ON branches (org_id, lower(name));

CREATE TABLE departments (
    id         uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    org_id     uuid         NOT NULL REFERENCES organizations (id),
    branch_id  uuid,
    name       varchar(120) NOT NULL,
    active     boolean      NOT NULL DEFAULT true,
    created_at timestamptz  NOT NULL DEFAULT now(),
    updated_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT departments_id_org_key UNIQUE (id, org_id),
    CONSTRAINT departments_branch_fk FOREIGN KEY (branch_id, org_id) REFERENCES branches (id, org_id)
);
CREATE UNIQUE INDEX departments_org_name_key ON departments (org_id, lower(name));

-- ---------------------------------------------------------------- users
CREATE TABLE users (
    id                  uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    org_id              uuid         NOT NULL REFERENCES organizations (id),
    email               varchar(254) NOT NULL,
    display_name        varchar(120) NOT NULL,
    password_hash       varchar(255),
    role_code           varchar(32)  NOT NULL REFERENCES roles (code),
    status              varchar(16)  NOT NULL,
    branch_id           uuid,
    department_id       uuid,
    failed_login_count  integer      NOT NULL DEFAULT 0,
    locked_until        timestamptz,
    last_login_at       timestamptz,
    password_changed_at timestamptz,
    version             bigint       NOT NULL DEFAULT 0,
    created_at          timestamptz  NOT NULL DEFAULT now(),
    updated_at          timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT users_id_org_key UNIQUE (id, org_id),
    CONSTRAINT users_email_lower_chk CHECK (email = lower(email)),
    CONSTRAINT users_status_chk CHECK (status IN ('INVITED', 'ACTIVE', 'SUSPENDED')),
    CONSTRAINT users_active_has_password_chk CHECK (status <> 'ACTIVE' OR password_hash IS NOT NULL),
    CONSTRAINT users_branch_manager_chk CHECK (role_code <> 'BRANCH_MANAGER' OR branch_id IS NOT NULL),
    CONSTRAINT users_branch_fk FOREIGN KEY (branch_id, org_id) REFERENCES branches (id, org_id),
    CONSTRAINT users_department_fk FOREIGN KEY (department_id, org_id) REFERENCES departments (id, org_id)
);
-- login is by e-mail, so the e-mail is unique across the whole platform
CREATE UNIQUE INDEX users_email_key ON users (email);
CREATE INDEX users_org_role_idx ON users (org_id, role_code);
CREATE INDEX users_org_branch_idx ON users (org_id, branch_id);

-- ---------------------------------------------------------------- tokens
-- Only the SHA-256 of a token is stored, never the token. family_id ties together every token that came from
-- one login, so a reused (stolen) refresh token can end the whole family.
CREATE TABLE refresh_tokens (
    id          uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    org_id      uuid         NOT NULL REFERENCES organizations (id),
    user_id     uuid         NOT NULL,
    family_id   uuid         NOT NULL,
    token_hash  char(64)     NOT NULL,
    issued_at   timestamptz  NOT NULL DEFAULT now(),
    expires_at  timestamptz  NOT NULL,
    -- hard end of the whole login session: rotation can slide expires_at, but never past this
    family_expires_at timestamptz NOT NULL,
    used_at     timestamptz,
    revoked_at  timestamptz,
    replaced_by uuid,
    user_agent  varchar(200),
    ip          varchar(45),
    CONSTRAINT refresh_tokens_hash_key UNIQUE (token_hash),
    CONSTRAINT refresh_tokens_user_fk FOREIGN KEY (user_id, org_id) REFERENCES users (id, org_id) ON DELETE CASCADE
);
CREATE INDEX refresh_tokens_user_idx ON refresh_tokens (user_id);
CREATE INDEX refresh_tokens_family_idx ON refresh_tokens (family_id);

-- one-time tokens: account activation now, password reset later
CREATE TABLE one_time_tokens (
    id         uuid        PRIMARY KEY DEFAULT gen_random_uuid(),
    org_id     uuid        NOT NULL REFERENCES organizations (id),
    user_id    uuid        NOT NULL,
    purpose    varchar(24) NOT NULL,
    token_hash char(64)    NOT NULL,
    expires_at timestamptz NOT NULL,
    used_at    timestamptz,
    created_at timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT one_time_tokens_hash_key UNIQUE (token_hash),
    CONSTRAINT one_time_tokens_purpose_chk CHECK (purpose IN ('ACTIVATION', 'PASSWORD_RESET')),
    CONSTRAINT one_time_tokens_user_fk FOREIGN KEY (user_id, org_id) REFERENCES users (id, org_id) ON DELETE CASCADE
);
CREATE INDEX one_time_tokens_user_idx ON one_time_tokens (user_id);

-- ---------------------------------------------------------------- audit log (append only)
-- org_id may be NULL for events that happen before anyone is known (a failed login for an unknown e-mail).
-- actor_user_id has no foreign key on purpose: the history must survive when a person is erased.
CREATE TABLE audit_logs (
    id            bigint       GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    org_id        uuid         REFERENCES organizations (id),
    actor_user_id uuid,
    action        varchar(64)  NOT NULL,
    entity_type   varchar(40),
    entity_id     varchar(64),
    outcome       varchar(12)  NOT NULL,
    ip            varchar(45),
    user_agent    varchar(200),
    details       jsonb        NOT NULL DEFAULT '{}'::jsonb,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT audit_logs_outcome_chk CHECK (outcome IN ('SUCCESS', 'FAILURE'))
);
CREATE INDEX audit_logs_org_time_idx ON audit_logs (org_id, created_at DESC);
CREATE INDEX audit_logs_actor_idx ON audit_logs (actor_user_id);
CREATE INDEX audit_logs_action_idx ON audit_logs (action);

CREATE FUNCTION audit_logs_block_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'audit_logs is append-only (% is not allowed)', TG_OP USING ERRCODE = 'insufficient_privilege';
END;
$$;

CREATE TRIGGER audit_logs_no_update_delete
    BEFORE UPDATE OR DELETE ON audit_logs
    FOR EACH ROW EXECUTE FUNCTION audit_logs_block_change();

CREATE TRIGGER audit_logs_no_truncate
    BEFORE TRUNCATE ON audit_logs
    FOR EACH STATEMENT EXECUTE FUNCTION audit_logs_block_change();
