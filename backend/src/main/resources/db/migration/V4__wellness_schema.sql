-- StressGuard AI Enterprise - the wellness data model (Phase 5)
--
-- Adds the nine tables that were still missing from the sixteen of the specification:
--   devices, consent_records, biometric_records, stress_predictions, user_baselines,
--   wellness_recommendations, notifications, reports, model_versions
-- and one helper table, biometric_daily_summaries (what is kept after the raw summaries expire).
--
-- The same rules as V1 apply: uuid keys, timestamptz, org_id on every tenant table, and COMPOSITE foreign keys
-- so the database itself refuses a row that points at another person's or another organisation's row.
-- On top of that, every table that holds ONE PERSON'S data has user_id too, and its links are
-- (x_id, user_id) pairs: a heart-rate record can only point at a device of the same person.
--
-- Row-Level Security and the privileges of the application role are in V5, the new permissions in V6.
--
-- What is NOT stored: raw sensor streams. A device sends ONE summary per window (normally one minute), see
-- documentation/DATABASE_SCHEMA.md. Every record says where it came from (source): MEASURED by a real device,
-- USER_ENTERED by the person, SIMULATED by a demo device, or UNAVAILABLE (a gap that is recorded as a gap).

-- ---------------------------------------------------------------- model versions (reference data)
-- One row per trained model, with its "model card". It holds no personal data, so it has no org_id.
CREATE TABLE model_versions (
    id                   uuid          PRIMARY KEY DEFAULT gen_random_uuid(),
    name                 varchar(64)   NOT NULL,
    version              varchar(32)   NOT NULL,
    algorithm            varchar(32)   NOT NULL,
    status               varchar(16)   NOT NULL DEFAULT 'CANDIDATE',
    intended_use         varchar(500)  NOT NULL,
    training_data        varchar(500)  NOT NULL,
    metrics              jsonb         NOT NULL DEFAULT '{}'::jsonb,
    limitations          varchar(1000) NOT NULL,
    -- A model may only be called clinically validated when a reference to the validation is given.
    clinically_validated boolean       NOT NULL DEFAULT false,
    validation_reference varchar(300),
    created_at           timestamptz   NOT NULL DEFAULT now(),
    activated_at         timestamptz,
    CONSTRAINT model_versions_name_version_key UNIQUE (name, version),
    CONSTRAINT model_versions_status_chk CHECK (status IN ('CANDIDATE', 'ACTIVE', 'RETIRED')),
    CONSTRAINT model_versions_active_chk CHECK (status <> 'ACTIVE' OR activated_at IS NOT NULL),
    CONSTRAINT model_versions_clinical_chk CHECK (NOT clinically_validated OR validation_reference IS NOT NULL)
);
-- at most one active version per model name
CREATE UNIQUE INDEX model_versions_one_active_idx ON model_versions (name) WHERE status = 'ACTIVE';

-- ---------------------------------------------------------------- devices
-- A device belongs to one person. SIMULATOR devices produce demo data and are always shown as such.
CREATE TABLE devices (
    id           uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    org_id       uuid         NOT NULL REFERENCES organizations (id),
    user_id      uuid         NOT NULL,
    name         varchar(80)  NOT NULL,
    device_type  varchar(24)  NOT NULL,
    manufacturer varchar(80),
    model        varchar(80),
    status       varchar(12)  NOT NULL DEFAULT 'ACTIVE',
    last_seen_at timestamptz,
    revoked_at   timestamptz,
    version      bigint       NOT NULL DEFAULT 0,
    created_at   timestamptz  NOT NULL DEFAULT now(),
    updated_at   timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT devices_id_org_key  UNIQUE (id, org_id),
    CONSTRAINT devices_id_user_key UNIQUE (id, user_id),
    CONSTRAINT devices_user_fk FOREIGN KEY (user_id, org_id) REFERENCES users (id, org_id),
    CONSTRAINT devices_type_chk CHECK (device_type IN ('BLE_HEART_RATE_BAND', 'SMARTWATCH', 'SMARTPHONE', 'SIMULATOR')),
    CONSTRAINT devices_status_chk CHECK (status IN ('ACTIVE', 'REVOKED')),
    CONSTRAINT devices_revoked_chk CHECK ((status = 'REVOKED') = (revoked_at IS NOT NULL))
);
CREATE INDEX devices_user_idx ON devices (user_id, created_at DESC);
-- two active devices of one person may not share a name (a revoked one frees its name)
CREATE UNIQUE INDEX devices_user_name_key ON devices (user_id, lower(name)) WHERE status = 'ACTIVE';

-- ---------------------------------------------------------------- consent (append only)
-- Every decision of a person is a new row; the newest row per (person, purpose) is the current state. Rows are
-- never changed or deleted: this is the proof of what the person agreed to, and when.
CREATE TABLE consent_records (
    id             bigint      GENERATED ALWAYS AS IDENTITY PRIMARY KEY,
    org_id         uuid        NOT NULL REFERENCES organizations (id),
    user_id        uuid        NOT NULL,
    purpose        varchar(32) NOT NULL,
    granted        boolean     NOT NULL,
    policy_version varchar(32) NOT NULL,
    ip             varchar(45),
    created_at     timestamptz NOT NULL DEFAULT now(),
    CONSTRAINT consent_records_user_fk FOREIGN KEY (user_id, org_id) REFERENCES users (id, org_id),
    CONSTRAINT consent_records_purpose_chk CHECK (purpose IN ('BIOMETRIC_PROCESSING', 'AGGREGATE_SHARING'))
);
CREATE INDEX consent_records_current_idx ON consent_records (user_id, purpose, id DESC);

CREATE FUNCTION consent_records_block_change() RETURNS trigger
    LANGUAGE plpgsql AS
$$
BEGIN
    RAISE EXCEPTION 'consent_records is append-only (% is not allowed)', TG_OP USING ERRCODE = 'insufficient_privilege';
END;
$$;

CREATE TRIGGER consent_records_no_update_delete
    BEFORE UPDATE OR DELETE ON consent_records
    FOR EACH ROW EXECUTE FUNCTION consent_records_block_change();

CREATE TRIGGER consent_records_no_truncate
    BEFORE TRUNCATE ON consent_records
    FOR EACH STATEMENT EXECUTE FUNCTION consent_records_block_change();

-- ---------------------------------------------------------------- biometric summaries
-- One row = one summary of one window (recorded_at is the START of the window; window_seconds is normally 60).
-- Which fields are filled depends on what the device can measure, so every measure may be empty.
CREATE TABLE biometric_records (
    id                   uuid          PRIMARY KEY DEFAULT gen_random_uuid(),
    org_id               uuid          NOT NULL REFERENCES organizations (id),
    user_id              uuid          NOT NULL,
    device_id            uuid,
    source               varchar(16)   NOT NULL,
    recorded_at          timestamptz   NOT NULL,
    window_seconds       integer       NOT NULL DEFAULT 60,
    heart_rate_bpm       smallint,
    hrv_rmssd_ms         numeric(6, 1),
    respiration_rate_bpm numeric(4, 1),
    skin_temperature_c   numeric(4, 1),
    eda_microsiemens     numeric(6, 2),
    steps                integer,
    quality_score        numeric(3, 2),
    received_at          timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT biometric_records_user_fk FOREIGN KEY (user_id, org_id) REFERENCES users (id, org_id),
    -- the device must belong to the SAME person
    CONSTRAINT biometric_records_device_fk FOREIGN KEY (device_id, user_id) REFERENCES devices (id, user_id),
    -- sending the same window twice must never create a second row (NULL device counts as one value)
    CONSTRAINT biometric_records_natural_key UNIQUE NULLS NOT DISTINCT (user_id, device_id, recorded_at),
    CONSTRAINT biometric_records_source_chk CHECK (source IN ('MEASURED', 'USER_ENTERED', 'SIMULATED', 'UNAVAILABLE')),
    CONSTRAINT biometric_records_window_chk CHECK (window_seconds BETWEEN 1 AND 3600),
    CONSTRAINT biometric_records_hr_chk CHECK (heart_rate_bpm BETWEEN 20 AND 250),
    CONSTRAINT biometric_records_hrv_chk CHECK (hrv_rmssd_ms BETWEEN 0 AND 500),
    CONSTRAINT biometric_records_resp_chk CHECK (respiration_rate_bpm BETWEEN 2 AND 80),
    CONSTRAINT biometric_records_temp_chk CHECK (skin_temperature_c BETWEEN 20 AND 45),
    CONSTRAINT biometric_records_eda_chk CHECK (eda_microsiemens BETWEEN 0 AND 200),
    CONSTRAINT biometric_records_steps_chk CHECK (steps BETWEEN 0 AND 20000),
    CONSTRAINT biometric_records_quality_chk CHECK (quality_score BETWEEN 0 AND 1),
    -- measured and simulated data always name their device; typed-in data never does
    CONSTRAINT biometric_records_device_rule_chk CHECK (
        (source IN ('MEASURED', 'SIMULATED') AND device_id IS NOT NULL)
        OR (source = 'USER_ENTERED' AND device_id IS NULL)
        OR source = 'UNAVAILABLE'),
    -- a gap carries no values; every other row carries at least one
    CONSTRAINT biometric_records_values_chk CHECK (
        CASE WHEN source = 'UNAVAILABLE'
             THEN num_nonnulls(heart_rate_bpm, hrv_rmssd_ms, respiration_rate_bpm, skin_temperature_c, eda_microsiemens,
                               steps, quality_score) = 0
             ELSE num_nonnulls(heart_rate_bpm, hrv_rmssd_ms, respiration_rate_bpm, skin_temperature_c, eda_microsiemens,
                               steps) >= 1
        END),
    -- a device reading must say how trustworthy it is
    CONSTRAINT biometric_records_quality_rule_chk CHECK (source NOT IN ('MEASURED', 'SIMULATED') OR quality_score IS NOT NULL)
);
CREATE INDEX biometric_records_user_time_idx ON biometric_records (user_id, recorded_at DESC);
CREATE INDEX biometric_records_time_idx ON biometric_records (recorded_at);
CREATE INDEX biometric_records_device_idx ON biometric_records (device_id) WHERE device_id IS NOT NULL;

-- MEASURED data must come from a real device and SIMULATED data from a simulator. A CHECK cannot look at another
-- table, so a trigger does it: nobody can pass demo data off as a measurement, whatever the application does.
CREATE FUNCTION biometric_records_check_source() RETURNS trigger
    LANGUAGE plpgsql AS
$$
DECLARE
    kind varchar(24);
BEGIN
    IF NEW.device_id IS NULL OR NEW.source NOT IN ('MEASURED', 'SIMULATED') THEN
        RETURN NEW;
    END IF;
    SELECT device_type INTO kind FROM devices WHERE id = NEW.device_id AND user_id = NEW.user_id;
    IF kind IS NULL THEN
        RAISE EXCEPTION 'device % is not visible for this person', NEW.device_id USING ERRCODE = 'check_violation';
    END IF;
    IF (kind = 'SIMULATOR') <> (NEW.source = 'SIMULATED') THEN
        RAISE EXCEPTION 'source % does not match device type %', NEW.source, kind USING ERRCODE = 'check_violation';
    END IF;
    RETURN NEW;
END;
$$;

CREATE TRIGGER biometric_records_source_matches_device
    BEFORE INSERT ON biometric_records
    FOR EACH ROW EXECUTE FUNCTION biometric_records_check_source();

-- ---------------------------------------------------------------- what remains after the raw summaries expire
-- The retention job turns raw summaries older than the retention period into one row per person, day (UTC) and
-- source, then deletes the raw rows. MEASURED and SIMULATED are never mixed. Gaps (UNAVAILABLE) are not counted.
CREATE TABLE biometric_daily_summaries (
    id                     uuid          PRIMARY KEY DEFAULT gen_random_uuid(),
    org_id                 uuid          NOT NULL REFERENCES organizations (id),
    user_id                uuid          NOT NULL,
    day                    date          NOT NULL,
    source                 varchar(16)   NOT NULL,
    sample_count           integer       NOT NULL,
    heart_rate_avg         numeric(5, 1),
    heart_rate_min         smallint,
    heart_rate_max         smallint,
    hrv_rmssd_avg_ms       numeric(6, 1),
    respiration_rate_avg   numeric(4, 1),
    skin_temperature_avg_c numeric(4, 1),
    eda_avg_microsiemens   numeric(6, 2),
    steps_total            bigint,
    quality_avg            numeric(3, 2),
    created_at             timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT biometric_daily_summaries_user_fk FOREIGN KEY (user_id, org_id) REFERENCES users (id, org_id),
    CONSTRAINT biometric_daily_summaries_key UNIQUE (user_id, day, source),
    CONSTRAINT biometric_daily_summaries_source_chk CHECK (source IN ('MEASURED', 'USER_ENTERED', 'SIMULATED')),
    CONSTRAINT biometric_daily_summaries_count_chk CHECK (sample_count > 0)
);
CREATE INDEX biometric_daily_summaries_day_idx ON biometric_daily_summaries (day);

-- ---------------------------------------------------------------- predictions (written by the AI engine, Phase 4)
-- stress_index is a WELLNESS INDICATOR from 0 to 100, not a medical measurement. data_basis says what the
-- inputs were, so a prediction made from simulated data can never look like one made from a real device.
CREATE TABLE stress_predictions (
    id                 uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    org_id             uuid         NOT NULL REFERENCES organizations (id),
    user_id            uuid         NOT NULL,
    model_version_id   uuid         NOT NULL REFERENCES model_versions (id),
    window_start       timestamptz  NOT NULL,
    window_end         timestamptz  NOT NULL,
    stress_index       numeric(5, 2) NOT NULL,
    level              varchar(12)  NOT NULL,
    confidence         numeric(3, 2) NOT NULL,
    data_basis         varchar(16)  NOT NULL,
    input_record_count integer      NOT NULL,
    explanation        jsonb        NOT NULL DEFAULT '{}'::jsonb,
    created_at         timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT stress_predictions_id_user_key UNIQUE (id, user_id),
    CONSTRAINT stress_predictions_user_fk FOREIGN KEY (user_id, org_id) REFERENCES users (id, org_id),
    CONSTRAINT stress_predictions_window_chk CHECK (window_end > window_start),
    CONSTRAINT stress_predictions_index_chk CHECK (stress_index BETWEEN 0 AND 100),
    CONSTRAINT stress_predictions_level_chk CHECK (level IN ('LOW', 'MODERATE', 'HIGH')),
    CONSTRAINT stress_predictions_confidence_chk CHECK (confidence BETWEEN 0 AND 1),
    CONSTRAINT stress_predictions_basis_chk CHECK (data_basis IN ('MEASURED', 'USER_ENTERED', 'SIMULATED', 'MIXED')),
    CONSTRAINT stress_predictions_inputs_chk CHECK (input_record_count >= 1)
);
CREATE INDEX stress_predictions_user_time_idx ON stress_predictions (user_id, window_start DESC);
CREATE INDEX stress_predictions_model_idx ON stress_predictions (model_version_id);

-- ---------------------------------------------------------------- personal baselines (computed from MEASURED data only)
CREATE TABLE user_baselines (
    id           uuid          PRIMARY KEY DEFAULT gen_random_uuid(),
    org_id       uuid          NOT NULL REFERENCES organizations (id),
    user_id      uuid          NOT NULL,
    metric       varchar(24)   NOT NULL,
    mean_value   numeric(8, 2) NOT NULL,
    std_dev      numeric(8, 2) NOT NULL,
    sample_count integer       NOT NULL,
    window_days  integer       NOT NULL,
    computed_at  timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT user_baselines_key UNIQUE (user_id, metric),
    CONSTRAINT user_baselines_user_fk FOREIGN KEY (user_id, org_id) REFERENCES users (id, org_id),
    CONSTRAINT user_baselines_metric_chk CHECK (metric IN ('HEART_RATE', 'HRV_RMSSD', 'RESPIRATION_RATE', 'SKIN_TEMPERATURE', 'EDA')),
    CONSTRAINT user_baselines_std_chk CHECK (std_dev >= 0),
    CONSTRAINT user_baselines_count_chk CHECK (sample_count >= 1 AND window_days >= 1)
);

-- ---------------------------------------------------------------- recommendations
CREATE TABLE wellness_recommendations (
    id            uuid          PRIMARY KEY DEFAULT gen_random_uuid(),
    org_id        uuid          NOT NULL REFERENCES organizations (id),
    user_id       uuid          NOT NULL,
    prediction_id uuid,
    category      varchar(16)   NOT NULL,
    title         varchar(120)  NOT NULL,
    body          varchar(1000) NOT NULL,
    origin        varchar(16)   NOT NULL,
    status        varchar(12)   NOT NULL DEFAULT 'NEW',
    expires_at    timestamptz,
    version       bigint        NOT NULL DEFAULT 0,
    created_at    timestamptz   NOT NULL DEFAULT now(),
    updated_at    timestamptz   NOT NULL DEFAULT now(),
    CONSTRAINT wellness_recommendations_user_fk FOREIGN KEY (user_id, org_id) REFERENCES users (id, org_id),
    -- the prediction it is based on must belong to the same person
    CONSTRAINT wellness_recommendations_prediction_fk FOREIGN KEY (prediction_id, user_id) REFERENCES stress_predictions (id, user_id),
    CONSTRAINT wellness_recommendations_category_chk CHECK (category IN ('BREATHING', 'BREAK', 'MOVEMENT', 'SLEEP', 'HYDRATION', 'SOCIAL', 'OTHER')),
    CONSTRAINT wellness_recommendations_origin_chk CHECK (origin IN ('RULE_BASED', 'MODEL', 'MANUAL')),
    CONSTRAINT wellness_recommendations_status_chk CHECK (status IN ('NEW', 'SEEN', 'DISMISSED', 'DONE'))
);
CREATE INDEX wellness_recommendations_user_idx ON wellness_recommendations (user_id, created_at DESC);
CREATE INDEX wellness_recommendations_prediction_idx ON wellness_recommendations (prediction_id) WHERE prediction_id IS NOT NULL;

-- ---------------------------------------------------------------- notifications
-- Always addressed to the person they are about. The text must never contain a biometric value.
CREATE TABLE notifications (
    id         uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    org_id     uuid         NOT NULL REFERENCES organizations (id),
    user_id    uuid         NOT NULL,
    type       varchar(32)  NOT NULL,
    title      varchar(120) NOT NULL,
    body       varchar(500) NOT NULL,
    channel    varchar(12)  NOT NULL DEFAULT 'IN_APP',
    status     varchar(12)  NOT NULL DEFAULT 'UNREAD',
    read_at    timestamptz,
    created_at timestamptz  NOT NULL DEFAULT now(),
    CONSTRAINT notifications_user_fk FOREIGN KEY (user_id, org_id) REFERENCES users (id, org_id),
    CONSTRAINT notifications_channel_chk CHECK (channel IN ('IN_APP', 'EMAIL', 'PUSH')),
    CONSTRAINT notifications_status_chk CHECK (status IN ('UNREAD', 'READ', 'DISMISSED'))
);
CREATE INDEX notifications_user_idx ON notifications (user_id, created_at DESC);

-- ---------------------------------------------------------------- reports
-- A report belongs to the person who requested it. Group reports (TEAM_AGGREGATE, ORG_AGGREGATE) are produced in
-- Phase 7 and only from consenting people, in groups of at least the configured minimum size.
CREATE TABLE reports (
    id                  uuid         PRIMARY KEY DEFAULT gen_random_uuid(),
    org_id              uuid         NOT NULL REFERENCES organizations (id),
    requested_by        uuid         NOT NULL,
    report_type         varchar(24)  NOT NULL,
    scope_branch_id     uuid,
    scope_department_id uuid,
    period_start        date         NOT NULL,
    period_end          date         NOT NULL,
    status              varchar(12)  NOT NULL DEFAULT 'QUEUED',
    group_size          integer,
    parameters          jsonb        NOT NULL DEFAULT '{}'::jsonb,
    result              jsonb,
    error_code          varchar(40),
    created_at          timestamptz  NOT NULL DEFAULT now(),
    completed_at        timestamptz,
    CONSTRAINT reports_requester_fk FOREIGN KEY (requested_by, org_id) REFERENCES users (id, org_id),
    CONSTRAINT reports_branch_fk FOREIGN KEY (scope_branch_id, org_id) REFERENCES branches (id, org_id),
    CONSTRAINT reports_department_fk FOREIGN KEY (scope_department_id, org_id) REFERENCES departments (id, org_id),
    CONSTRAINT reports_type_chk CHECK (report_type IN ('PERSONAL_SUMMARY', 'TEAM_AGGREGATE', 'ORG_AGGREGATE')),
    CONSTRAINT reports_status_chk CHECK (status IN ('QUEUED', 'RUNNING', 'READY', 'FAILED')),
    CONSTRAINT reports_period_chk CHECK (period_end >= period_start),
    CONSTRAINT reports_ready_chk CHECK (status <> 'READY' OR result IS NOT NULL),
    CONSTRAINT reports_group_chk CHECK (report_type = 'PERSONAL_SUMMARY' OR group_size IS NOT NULL OR status IN ('QUEUED', 'RUNNING', 'FAILED'))
);
CREATE INDEX reports_requester_idx ON reports (requested_by, created_at DESC);
CREATE INDEX reports_branch_idx ON reports (scope_branch_id) WHERE scope_branch_id IS NOT NULL;
CREATE INDEX reports_department_idx ON reports (scope_department_id) WHERE scope_department_id IS NOT NULL;
