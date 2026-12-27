-- StressGuard AI Enterprise - connect the AI engine (Phase 4, backend side)
--
-- The analysis of a person's own summaries is done by a separate service (the AI engine). This migration adds
-- what the backend needs to call it and to keep its answers, and nothing more:
--
--   1. a new consent purpose. Sending a person's summaries to another service is a different decision from letting
--      the service store them, so it has its own switch, off until the person turns it on;
--   2. three permissions, all about the person's OWN data (the same five roles as V6, never the Super Admin);
--   3. the model card of the one model the engine runs, so that every stored result points at a card that says what
--      the model is and what it is not;
--   4. the privilege to ADD and to DELETE the person's own results. Never to change one: a result is a record of what
--      was said at that moment. The row-level policy of V5 (own organisation AND own person) stays the only way in.

-- ---------------------------------------------------------------- 1. consent purpose
ALTER TABLE consent_records DROP CONSTRAINT consent_records_purpose_chk;
ALTER TABLE consent_records ADD CONSTRAINT consent_records_purpose_chk
    CHECK (purpose IN ('BIOMETRIC_PROCESSING', 'AGGREGATE_SHARING', 'STRESS_ANALYSIS'));

-- ---------------------------------------------------------------- 2. permissions
INSERT INTO permissions (code, description) VALUES
    ('ANALYSIS_RUN_OWN',      'Run the stress analysis on the own biometric summaries'),
    ('PREDICTION_READ_OWN',   'Read the own stored analysis results'),
    ('PREDICTION_DELETE_OWN', 'Delete the own stored analysis results');

INSERT INTO role_permissions (role_code, permission_code)
SELECT r.code, p.code
FROM (VALUES ('ORG_ADMIN'), ('HR_MANAGER'), ('BRANCH_MANAGER'), ('EMPLOYEE'), ('INDIVIDUAL')) AS r (code)
CROSS JOIN (VALUES ('ANALYSIS_RUN_OWN'), ('PREDICTION_READ_OWN'), ('PREDICTION_DELETE_OWN')) AS p (code);

-- ---------------------------------------------------------------- 3. the model card
-- The same facts as the engine's own card (GET /v1/model of the engine). The application checks, on every answer,
-- that the engine names a model that is registered here and that it makes no clinical claim this row does not back.
-- The limitations text is shorter than the engine's list (this column holds 1000 characters); the full list comes
-- with every analysis.
INSERT INTO model_versions (name, version, algorithm, status, intended_use, training_data, metrics, limitations,
                            clinically_validated, validation_reference, activated_at)
VALUES ('personal-baseline-deviation', '1.0.0', 'ROBUST_Z_WEIGHTED', 'ACTIVE',
        'Show a person how far their current resting signals are from their own usual resting state, with an explanation, for personal wellness awareness.',
        'None. Fixed formula (robust z-scores against the person''s own baseline, weighted, logistic map). Nothing was fitted to any dataset.',
        '{"accuracy": "not measured", "note": "no labelled data of real people has been used or collected"}'::jsonb,
        'Not a medical device: no diagnosis, no clinical validation, no use for employment, insurance or disciplinary decisions. '
        'Weights and thresholds are fixed design decisions that were never fitted; accuracy on real people has NOT been measured. '
        'The score is relative to the person''s own resting baseline, so the first days have no estimate and a person who is often stressed at rest gets a baseline that hides it. '
        'Movement, sleep, caffeine, illness, medication and self-reported stress are not (fully) considered. '
        'Confidence is data sufficiency, NOT the probability that the estimate is right. Results from SIMULATED data only prove that the software works.',
        false, NULL, now());

-- ---------------------------------------------------------------- 4. privileges
-- SELECT was granted in V5. No UPDATE: a stored result is never edited.
GRANT INSERT, DELETE ON stress_predictions TO ${app_role};
