-- StressGuard AI Enterprise - the daily sleep and mood check-in (data model, first part)
--
-- A person can note, once per day, how long they slept, how well they slept and how their mood was. These are
-- things the PERSON TYPES IN. No device measures them. So:
--
--   * every row says source = 'USER_ENTERED', and a CHECK makes any other value impossible (a typed-in note can
--     never be stored as MEASURED, and nothing here can be made to look like a device reading);
--   * the three scales are the person's own words turned into numbers (1 to 5). They are NOT a score, NOT a
--     diagnosis and NOT used by the stress analysis. There is no "recovery" value: nothing here is computed;
--   * there is no free text, so nothing here can hold a name, a phone number or a confession by accident;
--   * one row per person and day (the person's own calendar day). Saving the same day again replaces that day.
--
-- Like every other table of personal data: row-level security binds each row to its organisation AND its person
-- (an administrator, HR and a Super Admin cannot read it), the person has their own consent switch for it (off until
-- they turn it on), the person can delete one day, the data is in the download, and erase_person() removes it.
-- It is kept until the person deletes it or erases the account (there is no automatic expiry).

-- ---------------------------------------------------------------- 1. consent purpose
ALTER TABLE consent_records DROP CONSTRAINT consent_records_purpose_chk;
ALTER TABLE consent_records ADD CONSTRAINT consent_records_purpose_chk
    CHECK (purpose IN ('BIOMETRIC_PROCESSING', 'AGGREGATE_SHARING', 'STRESS_ANALYSIS', 'WELLNESS_CHECKIN'));

-- ---------------------------------------------------------------- 2. permissions (the person's OWN notes only)
INSERT INTO permissions (code, description) VALUES
    ('CHECKIN_WRITE_OWN',  'Save the own daily sleep and mood check-in'),
    ('CHECKIN_READ_OWN',   'Read the own daily sleep and mood check-ins'),
    ('CHECKIN_DELETE_OWN', 'Delete the own daily sleep and mood check-ins');

INSERT INTO role_permissions (role_code, permission_code)
SELECT r.code, p.code
FROM (VALUES ('ORG_ADMIN'), ('HR_MANAGER'), ('BRANCH_MANAGER'), ('EMPLOYEE'), ('INDIVIDUAL')) AS r (code)
CROSS JOIN (VALUES ('CHECKIN_WRITE_OWN'), ('CHECKIN_READ_OWN'), ('CHECKIN_DELETE_OWN')) AS p (code);

-- ---------------------------------------------------------------- 3. the table
CREATE TABLE wellness_checkins (
    id            uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    org_id        uuid         NOT NULL REFERENCES organizations (id),
    user_id       uuid         NOT NULL,
    day           date         NOT NULL,          -- the person's own calendar day; sleep_hours is the night that ENDED on this day
    sleep_hours   numeric(4, 2),
    sleep_quality smallint,                       -- 1 very poor, 2 poor, 3 fair, 4 good, 5 very good
    mood          smallint,                       -- 1 very low, 2 low, 3 okay, 4 good, 5 very good
    source        varchar(16)  NOT NULL DEFAULT 'USER_ENTERED',
    version       bigint       NOT NULL DEFAULT 0,
    created_at    timestamptz  NOT NULL DEFAULT now(),
    updated_at    timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT wellness_checkins_user_fk FOREIGN KEY (user_id, org_id) REFERENCES users (id, org_id),
    CONSTRAINT wellness_checkins_key UNIQUE (user_id, day),
    CONSTRAINT wellness_checkins_source_chk CHECK (source = 'USER_ENTERED'),
    CONSTRAINT wellness_checkins_sleep_hours_chk CHECK (sleep_hours BETWEEN 0 AND 24),
    CONSTRAINT wellness_checkins_sleep_quality_chk CHECK (sleep_quality BETWEEN 1 AND 5),
    CONSTRAINT wellness_checkins_mood_chk CHECK (mood BETWEEN 1 AND 5),
    -- an empty check-in says nothing: at least one of the three must be filled in
    CONSTRAINT wellness_checkins_not_empty_chk CHECK (sleep_hours IS NOT NULL OR sleep_quality IS NOT NULL OR mood IS NOT NULL)
);
CREATE INDEX wellness_checkins_day_idx ON wellness_checkins (user_id, day DESC);

-- ---------------------------------------------------------------- 4. row-level security: the person, and only the person
ALTER TABLE wellness_checkins ENABLE ROW LEVEL SECURITY;
ALTER TABLE wellness_checkins FORCE ROW LEVEL SECURITY;

CREATE POLICY wellness_checkins_owner ON wellness_checkins
    USING (org_id = app_org() AND user_id = app_user())
    WITH CHECK (org_id = app_org() AND user_id = app_user());

-- ---------------------------------------------------------------- 5. privileges
-- Add, read and delete the own rows. UPDATE only on the three values and the two bookkeeping columns: the person,
-- the organisation, the day and the source can never be changed after the row exists.
GRANT SELECT, INSERT, DELETE ON wellness_checkins TO ${app_role};
GRANT UPDATE (sleep_hours, sleep_quality, mood, version, updated_at) ON wellness_checkins TO ${app_role};

-- ---------------------------------------------------------------- 6. erasure (V8's function, with check-ins added)
-- Same rules as V8 and nothing else changed: the caller must be the person, the platform operator and the last
-- administrator are refused, and the whole function rolls back if the account row could not be removed.
CREATE OR REPLACE FUNCTION erase_person(p_user uuid) RETURNS jsonb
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
    n_daily bigint; n_chk bigint; n_dev bigint; n_cons bigint; n_ref bigint; n_otp bigint; n_user bigint;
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
    DELETE FROM wellness_checkins        WHERE user_id = p_user AND org_id = v_org;       GET DIAGNOSTICS n_chk = ROW_COUNT;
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
        'biometricRecords', n_bio, 'dailySummaries', n_daily, 'checkins', n_chk, 'analysisResults', n_preds, 'devices', n_dev,
        'consentRecords', n_cons, 'sessions', n_ref, 'oneTimeTokens', n_otp, 'baselines', n_bases,
        'recommendations', n_recs, 'notifications', n_notes, 'reports', n_reports,
        'organisationAnonymised', v_anonymised);
END;
$$;
