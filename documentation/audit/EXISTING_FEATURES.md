# Existing features

Date: 2026-12-27. One row per feature. "Proved by" names the evidence that exists today. A feature is only called working when something ran.

Status words:

- **WORKS (tested)**: an automatic test ran today and passed. This proves the code, not real-world use.
- **WORKS (live check)**: also called on the live copy by me.
- **FAKE-BAND ONLY**: built and tested with a made-up band; never tried with real hardware.
- **API ONLY**: the backend can do it; no screen uses it.
- **TABLE ONLY**: a database table exists; nothing can fill it.

## 1. Accounts and access

| Feature | Status | Proved by |
|---|---|---|
| Register as a person (`INDIVIDUAL`) or a company (`ORG_ADMIN`) | WORKS (tested, used by the web screen) | `AuthFlowTest`, web run |
| Sign in with e-mail and password | WORKS (tested) | `AuthFlowTest` |
| Argon2id password hashing, 12 to 128 characters | WORKS (tested) | `PasswordServiceTest` |
| Same 401 text for wrong password, unknown e-mail, locked, suspended, not activated | WORKS (tested) | `AuthFlowTest` |
| Lock after 5 wrong passwords for 15 minutes | WORKS (tested) | `AuthFlowTest` |
| Access token (HS256, 15 min) and refresh token (single use, rotation, 30-day end, reuse ends the session) | WORKS (tested) | `TokenAttackTest` (12 attacks), `AuthFlowTest` |
| Sign out ends the session at the server | WORKS (tested, also in a browser) | `AuthFlowTest`, web run |
| Change password (signs other sessions out) | WORKS (tested) | `AuthFlowTest` |
| Invitation and account activation | WORKS only with a development switch; there is no e-mail | `AuthFlowTest` |
| Role-based access: 6 roles, permission check on every endpoint | WORKS (tested): 39 endpoints x 6 roles | `RbacTest` |
| Suspend and reactivate a person or an organisation (acts on the next request) | WORKS (tested) | `RbacTest` |
| Organisation structure: branches and departments | API ONLY | `StructureAndPeopleTest` |

## 2. Privacy and consent

| Feature | Status | Proved by |
|---|---|---|
| Two consents: `BIOMETRIC_PROCESSING` and `STRESS_ANALYSIS`, versioned by notice number | WORKS (tested, used by the web screen) | `ConsentApiTest` |
| Withdrawal stops new data and new analysis at once | WORKS (tested) | `ConsentApiTest` |
| Consent log append-only for every role, including the owner | WORKS (tested) | `PersonalDataSecurityTest` |
| Personal data private to the person, **also from the company's own admin** and the platform operator | WORKS (tested straight against PostgreSQL) | `DatabaseSecurityTest`, `PersonalDataSecurityTest` |
| Retention: summaries rolled up to daily after 90 days, deleted; daily summaries deleted after 730 days (defaults) | WORKS (tested) | `RetentionTest` |
| No health value in logs or the audit log | WORKS (tested) | `BiometricIngestionTest`, `RetentionTest`, mutation check |
| **Privacy notice text** | **Does not exist** (only a version number) | |

## 3. Devices and readings

| Feature | Status | Proved by |
|---|---|---|
| Register, rename, revoke own devices (types incl. `BLE_HEART_RATE_BAND`, `SIMULATOR`) | WORKS (tested, used by the web screen) | `DeviceApiTest` |
| Send 1 to 1000 summaries per call, all-or-nothing, every field range-checked, first write wins per device and start time | WORKS (tested) | `BiometricIngestionTest` (21) |
| Honest labels `MEASURED`, `USER_ENTERED`, `SIMULATED`, `UNAVAILABLE` enforced in code **and** in the database | WORKS (tested) | `PersonalDataSecurityTest`, `MigrationTest` |
| Read own summaries (list and daily) | WORKS (tested) | `BiometricIngestionTest` |
| Edit or delete a single reading | **No** (by design: no UPDATE right; delete only by the retention job) | `PersonalDataSecurityTest` |

## 4. Analysis

| Feature | Status | Proved by |
|---|---|---|
| Wellness index 0 to 100, level LOW/MODERATE/HIGH, confidence, per-signal explanation, against the person's own resting baseline | WORKS (tested). **Fixed formula, not a trained model. Accuracy unmeasured.** | engine 70 tests; `AnalysisApiTest` (17 broken engine answers) |
| `INSUFFICIENT_DATA` with reasons (for example `BASELINE_NOT_READY`, `TOO_FEW_RECORDS_IN_WINDOW`) | WORKS (tested). Needs 100 resting windows on at least 3 days | engine tests |
| Unusual-pattern detection, trend over days, one-day forecast, suggestion text | WORKS (tested) as documented formulas | engine tests |
| Only after both consents; only the person's own signals; real and demo data never mixed; engine answer checked before storing | WORKS (tested) | `AnalysisApiTest` |
| Stored results, read and delete own | WORKS (tested) | `PersonalDataSecurityTest` |
| Model registry row (`model_versions`) | WORKS (tested). One model registered | `AnalysisApiTest` |
| Engine on its own, key-protected, no storage | WORKS (live check: `/health` 200) | engine tests, live call today |
| Model drift monitoring, cross-validation, precision/recall/F1/ROC-AUC | **Not present** | |

## 5. Web screen

| Feature | Status | Proved by |
|---|---|---|
| Sign up, sign in, sign out, session kept per tab | WORKS (tested, run in a real browser) | 168 web tests; earlier browser run |
| Consent switches, "waking up" hint for cold start | WORKS (tested) | web tests |
| Demo data (made-up, labelled `SIMULATED`) | WORKS (tested) | `demo` tests |
| **Bluetooth heart-rate band step** (Web Bluetooth, one `MEASURED` summary per minute, HRV only from clean beat gaps, reconnect, wake lock, no band name stored) | **FAKE-BAND ONLY**: 53 unit tests and a 6-minute real-clock browser run (27 of 27 checks) with a made-up band. Never tried with a real band | `band.test.mjs`, `ble.test.mjs`, browser run |
| Analysis result with gauge, signal list, trend chart with forecast | WORKS (tested). Charts are hand-drawn SVG | web tests |
| Install on a phone (manifest, icons, service worker, 15 files cached, offline start page) | WORKS (live check, installable with no errors). Not yet tried by hand on a phone | `pwa.test.mjs`, live Edge check today |
| Safety: strict content policy, no `innerHTML`, no inline script, only the backend address allowed | WORKS (tested by rules, not by an attack) | `security.test.mjs` |

## 6. Operations and documents

| Feature | Status |
|---|---|
| Health endpoints (`/actuator/health`, liveness, readiness; engine `/health`) | WORKS (live check) |
| API description (Swagger UI and `/v3/api-docs`), 45 endpoints, every failure in one format with a request id | WORKS (tested). **Public with no off-switch** |
| Audit log: login, failures, changes, denials; append-only for every database role | WORKS (tested) |
| Database migrations V1 to V7 (Flyway), migrations run as the owner, the app connects as a restricted role | WORKS (tested) |
| Docker images for backend and engine; one-PC copy through a temporary tunnel | WORKS (used earlier) |
| Live test copies on Vercel + Neon | WORKS (live check today) |
| Documents: README, ARCHITECTURE, SECURITY (53 limits), TESTING, DEPLOYMENT, INSTALLATION, DATABASE_SCHEMA, API_DOCUMENTATION, CHANGELOG, MODEL_CARD | Exist |

## 7. Things that exist as structure only (do not count as features)

`user_baselines`, `wellness_recommendations`, `notifications`, `reports` (tables only); `PASSWORD_RESET` token purpose (no code); empty folders `frontend/`, `infrastructure/`, `monitoring/`, `deployment/`, `scripts/`, `services/`, `testing/`; `render.yaml` (never applied).

## 8. Known broken things

None found by the test suites today (494 of 494 pass). The known **gaps** are in `MISSING_FEATURES.md`. The known **risks** are in `SECURITY_AUDIT.md`.
