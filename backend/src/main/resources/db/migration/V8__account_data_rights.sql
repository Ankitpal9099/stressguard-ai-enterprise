-- StressGuard AI Enterprise - the right to erase and to download one's own data (Phase 1 of the audit roadmap)
--
-- Until now NOTHING could remove a person: the application role has no DELETE right on people, devices or
-- consent (on purpose, tested). That kept data safe from bugs, but it also meant a person could not leave.
--
-- This migration adds ONE controlled way, and keeps every other door closed:
--
--   * a function erase_person(uuid) owned by the migration owner (SECURITY DEFINER). The application role gets
--     EXECUTE on it and still gets NO DELETE right on any table.
--   * the function refuses unless the signed-in person (app.user, set by the connection wrapper, never by request
--     data) IS the person named. Nobody can erase another person through it, not even an Org Admin or Super Admin.
--   * inside the function a transaction-local flag app.erasing = 'on' is set. Narrow DELETE policies (own rows
--     only) and one exception in the consent-log trigger work only while that flag is on.
--   * the Super Admin account and the last administrator of a company with other people cannot be erased.
--   * the organisation row of a person who leaves alone is anonymised (name, slug, suspended). It is not deleted,
--     because the append-only audit log refers to it.
--
-- NOT erased, on purpose: audit_logs. The log is append-only for every role. After an erasure it still holds the
-- old internal person id, times, IP address and browser text of past actions, and a few free texts the person typed
-- (a device name, a refused path). It holds no e-mail, no name, no reading and no result. See documentation/SECURITY.md.

-- ---------------------------------------------------------------- permissions
INSERT INTO permissions (code, description) VALUES
    ('ACCOUNT_ERASE_OWN', 'Erase the own account and all own personal data'),
    ('DATA_EXPORT_OWN',   'Download a copy of all own personal data');

INSERT INTO role_permissions (role_code, permission_code)
SELECT r.code, p.code
FROM (VALUES ('ORG_ADMIN'), ('HR_MANAGER'), ('BRANCH_MANAGER'), ('EMPLOYEE'), ('INDIVIDUAL')) AS r (code)
CROSS JOIN (VALUES ('ACCOUNT_ERASE_OWN'), ('DATA_EXPORT_OWN')) AS p (code);

-- ---------------------------------------------------------------- the erasure flag
CREATE FUNCTION app_erasing() RETURNS boolean
    LANGUAGE sql STABLE AS
$$ SELECT COALESCE(current_setting('app.erasing', true), '') = 'on' $$;

-- The consent log stays append-only: no UPDATE, no TRUNCATE, and DELETE only while erase_person() runs.
CREATE OR REPLACE FUNCTION consent_records_block_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    IF TG_OP = 'DELETE' AND app_erasing() THEN
        RETURN OLD;
    END IF;
    RAISE EXCEPTION 'consent_records is append-only (% is not allowed)', TG_OP USING ERRCODE = 'insufficient_privilege';
END;
$$;

-- ---------------------------------------------------------------- narrow DELETE policies (own rows, only while erasing)
-- The other person-level tables already have a policy for every command (V5); these three had read/insert only.
CREATE POLICY consent_records_erase ON consent_records FOR DELETE
    USING (app_erasing() AND org_id = app_org() AND user_id = app_user());
CREATE POLICY biometric_records_erase ON biometric_records FOR DELETE
    USING (app_erasing() AND org_id = app_org() AND user_id = app_user());
CREATE POLICY biometric_daily_summaries_erase ON biometric_daily_summaries FOR DELETE
    USING (app_erasing() AND org_id = app_org() AND user_id = app_user());

-- ---------------------------------------------------------------- the one controlled way
-- SQLSTATEs used (the application maps them): 42501 = the caller is not this person; SG404 = no such person;
-- SG409 = refused for a business reason (the message says which: PLATFORM_OPERATOR or LAST_ADMIN).
CREATE FUNCTION erase_person(p_user uuid) RETURNS jsonb
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = public, pg_temp
AS
$$
DECLARE
    v_org        uuid := app_org();
    v_role       text;
    v_org_type   text;
    v_others     bigint;
    v_other_adm  bigint;
    v_anonymised boolean := false;
    n_reports bigint; n_recs bigint; n_notes bigint; n_bases bigint; n_preds bigint; n_bio bigint;
    n_daily bigint; n_dev bigint; n_cons bigint; n_ref bigint; n_otp bigint; n_user bigint;
BEGIN
    IF p_user IS NULL OR v_org IS NULL OR app_user() IS DISTINCT FROM p_user THEN
        RAISE EXCEPTION 'erase_person: the caller is not this person' USING ERRCODE = '42501';
    END IF;

    SELECT u.role_code, o.type INTO v_role, v_org_type
    FROM users u JOIN organizations o ON o.id = u.org_id
    WHERE u.id = p_user AND u.org_id = v_org
    FOR UPDATE OF u;
    IF NOT FOUND THEN
        RAISE EXCEPTION 'erase_person: no such person' USING ERRCODE = 'SG404';
    END IF;

    IF v_role = 'SUPER_ADMIN' OR v_org_type = 'PLATFORM' THEN
        RAISE EXCEPTION 'PLATFORM_OPERATOR' USING ERRCODE = 'SG409';
    END IF;

    SELECT count(*) INTO v_others FROM users WHERE org_id = v_org AND id <> p_user;
    IF v_role = 'ORG_ADMIN' AND v_others > 0 THEN
        SELECT count(*) INTO v_other_adm FROM users
        WHERE org_id = v_org AND id <> p_user AND role_code = 'ORG_ADMIN' AND status = 'ACTIVE';
        IF v_other_adm = 0 THEN
            RAISE EXCEPTION 'LAST_ADMIN' USING ERRCODE = 'SG409';
        END IF;
    END IF;

    PERFORM set_config('app.erasing', 'on', true);   -- transaction-local: gone at commit or rollback

    -- children first (foreign keys), the person last
    DELETE FROM reports                  WHERE requested_by = p_user AND org_id = v_org;  GET DIAGNOSTICS n_reports = ROW_COUNT;
    DELETE FROM wellness_recommendations WHERE user_id = p_user AND org_id = v_org;       GET DIAGNOSTICS n_recs = ROW_COUNT;
    DELETE FROM notifications            WHERE user_id = p_user AND org_id = v_org;       GET DIAGNOSTICS n_notes = ROW_COUNT;
    DELETE FROM user_baselines           WHERE user_id = p_user AND org_id = v_org;       GET DIAGNOSTICS n_bases = ROW_COUNT;
    DELETE FROM stress_predictions       WHERE user_id = p_user AND org_id = v_org;       GET DIAGNOSTICS n_preds = ROW_COUNT;
    DELETE FROM biometric_records        WHERE user_id = p_user AND org_id = v_org;       GET DIAGNOSTICS n_bio = ROW_COUNT;
    DELETE FROM biometric_daily_summaries WHERE user_id = p_user AND org_id = v_org;      GET DIAGNOSTICS n_daily = ROW_COUNT;
    DELETE FROM devices                  WHERE user_id = p_user AND org_id = v_org;       GET DIAGNOSTICS n_dev = ROW_COUNT;
    DELETE FROM consent_records          WHERE user_id = p_user AND org_id = v_org;       GET DIAGNOSTICS n_cons = ROW_COUNT;
    DELETE FROM refresh_tokens           WHERE user_id = p_user AND org_id = v_org;       GET DIAGNOSTICS n_ref = ROW_COUNT;
    DELETE FROM one_time_tokens          WHERE user_id = p_user AND org_id = v_org;       GET DIAGNOSTICS n_otp = ROW_COUNT;
    DELETE FROM users                    WHERE id = p_user AND org_id = v_org;             GET DIAGNOSTICS n_user = ROW_COUNT;

    -- A row-level-security rule hides rows instead of failing. If the person's own row was hidden from the DELETE,
    -- stop here: the whole function rolls back, so nobody is ever told "erased" while the account still exists.
    IF n_user <> 1 THEN
        RAISE EXCEPTION 'erase_person: the account row could not be removed' USING ERRCODE = 'XX000';
    END IF;

    -- nobody is left in the organisation: remove what names it (the row stays: the audit log refers to it)
    IF v_others = 0 THEN
        UPDATE organizations
        SET name = 'Erased account', slug = 'erased-' || replace(id::text, '-', ''), status = 'SUSPENDED',
            version = version + 1, updated_at = now()
        WHERE id = v_org;
        v_anonymised := true;
    END IF;

    RETURN jsonb_build_object(
        'biometricRecords', n_bio, 'dailySummaries', n_daily, 'analysisResults', n_preds, 'devices', n_dev,
        'consentRecords', n_cons, 'sessions', n_ref, 'oneTimeTokens', n_otp, 'baselines', n_bases,
        'recommendations', n_recs, 'notifications', n_notes, 'reports', n_reports,
        'organisationAnonymised', v_anonymised);
END;
$$;

REVOKE ALL ON FUNCTION erase_person(uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION erase_person(uuid) TO ${app_role};
