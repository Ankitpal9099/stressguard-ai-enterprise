-- StressGuard AI Enterprise - who may see the wellness data (Phase 5)
--
-- V2 isolates ORGANISATIONS from each other. The tables of V4 hold something more private: the data of ONE PERSON.
-- Inside one organisation, the administrator, the HR manager and the colleagues must not read a person's heart
-- rate either. So the policies here need two things to match, not one:
--
--     org_id = app_org()   AND   user_id = app_user()
--
-- app.user is a sixth per-connection setting, set by the connection wrapper from the signed-in person (never from
-- request data). Nobody else gets a policy on these rows: not an Org Admin, not HR, not a Super Admin, and not
-- the platform scope. Group views (Phase 7) will add narrow, separate, tested ways to see AGGREGATES; they will
-- never widen these policies.
--
-- One exception exists, on purpose and in the open: the retention job. It runs with app.job = 'RETENTION' (set only by
-- code in com.stressguard.biometrics, enforced by an architecture test) and may read, summarise and delete
-- expired biometric rows of every person. It cannot read anything else.
--
-- Tables whose data the application does not write yet (predictions, baselines, recommendations, notifications,
-- reports) get their policies now but only SELECT as a privilege. The migration of the phase that starts writing
-- them adds the privilege, together with its tests.

CREATE FUNCTION app_user() RETURNS uuid
    LANGUAGE sql STABLE AS
$$ SELECT NULLIF(current_setting('app.user', true), '')::uuid $$;

CREATE FUNCTION app_job() RETURNS text
    LANGUAGE sql STABLE AS
$$ SELECT NULLIF(current_setting('app.job', true), '') $$;

-- ---------------------------------------------------------------- turn it on
ALTER TABLE devices                   ENABLE ROW LEVEL SECURITY;  ALTER TABLE devices                   FORCE ROW LEVEL SECURITY;
ALTER TABLE consent_records           ENABLE ROW LEVEL SECURITY;  ALTER TABLE consent_records           FORCE ROW LEVEL SECURITY;
ALTER TABLE biometric_records         ENABLE ROW LEVEL SECURITY;  ALTER TABLE biometric_records         FORCE ROW LEVEL SECURITY;
ALTER TABLE biometric_daily_summaries ENABLE ROW LEVEL SECURITY;  ALTER TABLE biometric_daily_summaries FORCE ROW LEVEL SECURITY;
ALTER TABLE stress_predictions        ENABLE ROW LEVEL SECURITY;  ALTER TABLE stress_predictions        FORCE ROW LEVEL SECURITY;
ALTER TABLE user_baselines            ENABLE ROW LEVEL SECURITY;  ALTER TABLE user_baselines            FORCE ROW LEVEL SECURITY;
ALTER TABLE wellness_recommendations  ENABLE ROW LEVEL SECURITY;  ALTER TABLE wellness_recommendations  FORCE ROW LEVEL SECURITY;
ALTER TABLE notifications             ENABLE ROW LEVEL SECURITY;  ALTER TABLE notifications             FORCE ROW LEVEL SECURITY;
ALTER TABLE reports                   ENABLE ROW LEVEL SECURITY;  ALTER TABLE reports                   FORCE ROW LEVEL SECURITY;

-- ---------------------------------------------------------------- policies: the person, and only the person
CREATE POLICY devices_owner ON devices
    USING (org_id = app_org() AND user_id = app_user())
    WITH CHECK (org_id = app_org() AND user_id = app_user());

-- consent: read and add. (No UPDATE or DELETE policy, and a trigger blocks them even for the owner.)
CREATE POLICY consent_records_owner_read ON consent_records FOR SELECT
    USING (org_id = app_org() AND user_id = app_user());
CREATE POLICY consent_records_owner_insert ON consent_records FOR INSERT
    WITH CHECK (org_id = app_org() AND user_id = app_user());

-- biometric summaries: the person reads and adds. Nobody changes a row. Deleting is the retention job's task alone.
CREATE POLICY biometric_records_owner_read ON biometric_records FOR SELECT
    USING (org_id = app_org() AND user_id = app_user());
CREATE POLICY biometric_records_owner_insert ON biometric_records FOR INSERT
    WITH CHECK (org_id = app_org() AND user_id = app_user());
CREATE POLICY biometric_records_retention_read ON biometric_records FOR SELECT
    USING (app_job() = 'RETENTION');
CREATE POLICY biometric_records_retention_delete ON biometric_records FOR DELETE
    USING (app_job() = 'RETENTION');

-- daily summaries: the person reads; the retention job writes and expires them
CREATE POLICY biometric_daily_summaries_owner_read ON biometric_daily_summaries FOR SELECT
    USING (org_id = app_org() AND user_id = app_user());
CREATE POLICY biometric_daily_summaries_retention_read ON biometric_daily_summaries FOR SELECT
    USING (app_job() = 'RETENTION');
CREATE POLICY biometric_daily_summaries_retention_insert ON biometric_daily_summaries FOR INSERT
    WITH CHECK (app_job() = 'RETENTION');
CREATE POLICY biometric_daily_summaries_retention_delete ON biometric_daily_summaries FOR DELETE
    USING (app_job() = 'RETENTION');

CREATE POLICY stress_predictions_owner ON stress_predictions
    USING (org_id = app_org() AND user_id = app_user())
    WITH CHECK (org_id = app_org() AND user_id = app_user());
CREATE POLICY user_baselines_owner ON user_baselines
    USING (org_id = app_org() AND user_id = app_user())
    WITH CHECK (org_id = app_org() AND user_id = app_user());
CREATE POLICY wellness_recommendations_owner ON wellness_recommendations
    USING (org_id = app_org() AND user_id = app_user())
    WITH CHECK (org_id = app_org() AND user_id = app_user());
CREATE POLICY notifications_owner ON notifications
    USING (org_id = app_org() AND user_id = app_user())
    WITH CHECK (org_id = app_org() AND user_id = app_user());

-- reports: the person who asked for it. (A shared view of group reports can be added later; the default is closed.)
CREATE POLICY reports_owner ON reports
    USING (org_id = app_org() AND requested_by = app_user())
    WITH CHECK (org_id = app_org() AND requested_by = app_user());

-- ---------------------------------------------------------------- privileges of the application role
GRANT SELECT ON model_versions TO ${app_role};          -- reference data: read only. Changes need a migration.

GRANT SELECT, INSERT ON devices TO ${app_role};
GRANT UPDATE (name, status, last_seen_at, revoked_at, version, updated_at) ON devices TO ${app_role};

GRANT SELECT, INSERT ON consent_records TO ${app_role};

GRANT SELECT, INSERT, DELETE ON biometric_records TO ${app_role};              -- no UPDATE: a record is never edited
GRANT SELECT, INSERT, DELETE ON biometric_daily_summaries TO ${app_role};      -- written and expired by the retention job

GRANT SELECT ON stress_predictions, user_baselines, wellness_recommendations, notifications, reports TO ${app_role};
