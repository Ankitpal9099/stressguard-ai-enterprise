# Missing features

Date: 2026-12-27. Every requirement of the "industry-level platform" master prompt, compared with the project as audited. Section numbers follow the prompt.

State: **DONE** (built and tested), **PARTLY** (some of it exists), **MISSING** (nothing exists).
"Needs" says what is required from outside the code: an account or service, a cost, hardware, data, or a legal reviewer. These are the things I cannot decide or do alone.

## 2. Real user system

| Requirement | State | What exists | What is missing | Needs |
|---|---|---|---|---|
| Registration and login | DONE | Open sign-up, Argon2id, lockout, rate limit | Bot protection | CAPTCHA service (optional) |
| E-mail verification with OTP | **MISSING** | `one_time_tokens` table (purposes `ACTIVATION`, `PASSWORD_RESET`) | A purpose `EMAIL_VERIFY`, code generation, expiry, attempt limits, an e-mail sender, screens | **An e-mail service account** |
| Forgot password and reset | **MISSING** | Token table only | Endpoints, e-mail, screens, session revocation | E-mail service |
| Secure session management | PARTLY | Short access token, rotating refresh token, reuse detection | A list of own sessions and "sign out the others"; MFA; server-side check of token age after password change in the same second (item 7) | |
| Role-based access control | DONE | 6 roles, permission per endpoint, 39 x 6 tested | | |
| Individual dashboard | PARTLY | Result gauge, signals, trend | See section 5 | |
| Individual health-data history | PARTLY | `GET /biometrics`, `/biometrics/daily` exist | No screen shows history | |
| User profile management | **MISSING for the person themselves** | An admin permission `USER_UPDATE` can change name, branch and department (`PUT /users/{id}`). An `INDIVIDUAL` has only `ORG_READ` and the four own-data permissions | A "my profile" endpoint and screen: change own name, change e-mail (needs verification, SA-02), see own sessions | |
| **Account deletion** | **BUILT, PUSHED AND DEPLOYED (Phase 1, 2026-12-27); run once on the live copy with a made-up person, 26 of 26 checks** | Migration V8 `erase_person`, `POST /api/v1/me/erasure`, screen, 15 + 1 tests, browser run 32 of 32 | Exercise it once on the live copy; remove the 3 live demo people | The security log and provider backups are not erased; consent rows are deleted too (lawyer question) |
| **Personal data export** | **MISSING** | | Endpoint and file format (JSON, CSV) with tests | |
| Consent management | DONE (API + screen) | Two consents, versioned, log | A real privacy notice text; more purposes if needed | Lawyer for the text |

## 3. Real Bluetooth device integration

| Requirement | State | What exists | What is missing | Needs |
|---|---|---|---|---|
| Real BLE scanning | **LIMITED BY THE BROWSER** | Chrome's chooser shows nearby heart-rate bands when the person taps Connect | A web page **cannot scan silently**; only the chooser exists. A native Android app could scan | Decision: stay web, or build a native app |
| Connect, disconnect | FAKE-BAND ONLY | `ble.js` | Real band test | **Your phone and band** |
| Heart rate from the standard service | FAKE-BAND ONLY | Parser for characteristic `0x2A37` | Real band test, other makes | Hardware |
| HRV only with enough valid beat gaps | FAKE-BAND ONLY | RMSSD only with at least 30 gaps in the minute and 80 % clean | Validation against a reference | Reference device |
| Signal quality | PARTLY | Quality = valid seconds out of 60 per minute | Contact-quality from the strap; per-sample checks beyond range | |
| Disconnection detection and automatic reconnect | FAKE-BAND ONLY | Reconnect after 2, 4, 8, 15 s, 12 tries | Real band; behaviour when the phone sleeps | Hardware |
| Live measurement dashboard | PARTLY | Live bpm, stored count, last stored time, state | A proper live chart | |
| Accurate timestamps | PARTLY | Clock minute from the phone's clock; the server rejects times more than 5 minutes ahead | Clock-drift handling | |
| No fabricated readings | DONE | Thin minutes are skipped, never filled; demo data labelled `SIMULATED` | | |
| Labels MEASURED / ESTIMATED / MISSING | PARTLY | Four stored labels | Show `ESTIMATED` on every derived number; show `MISSING` for gaps (see `PROJECT_AUDIT.md` section 10) | |
| Test real devices; document limits | **MISSING** | The older demo worked with a real band on a Pixel 7a | A written test protocol and device matrix for StressGuard | **Your phone and band** (and any other band you own) |
| Browser limits | PARTLY | Documented: Chrome and Edge only, HTTPS, page must stay open | Full matrix | |

Browser facts to keep in the documents: iPhone browsers (Safari, Chrome on iOS) do **not** support Web Bluetooth; Firefox does not; the page must stay in front with the screen on, because a web page is not allowed to read a band in the background.

## 4. AI and machine-learning analysis

| Requirement | State | What exists | What is missing | Needs |
|---|---|---|---|---|
| Preprocessing, baseline, HR and HRV analysis, signal-quality checks | DONE (as a formula) | Rest windows, quality at least 0.5, robust z-scores | | |
| Feature engineering | PARTLY | A few robust features | A documented feature set for a learned model (RMSSD, SDNN, pNN50, frequency features, trends) | |
| **Trained stress classifier** | **MISSING** | A fixed formula | Training, validation | **Labelled datasets of real people** |
| Cross-validation (by person, not by row) | **MISSING** | | | Datasets |
| Precision, recall, F1, ROC-AUC reporting | **MISSING** | | Evaluation code and a report | Datasets |
| Independent validation data | **MISSING** | | A held-out set of different people | Datasets |
| Model version tracking | PARTLY | `model_versions` table, one row | Registry entry per trained model with metrics, data description and hash | |
| Prediction confidence | PARTLY | A data-sufficiency score (0 to 1), **not** a probability | Calibrated probability for a learned model | |
| Drift monitoring | **MISSING** | | Input and output monitoring job and alerts | A place to run it |
| "INSUFFICIENT DATA – MORE MEASUREMENTS REQUIRED" | PARTLY | The engine returns `INSUFFICIENT_DATA` with reasons | Use the exact wording on the screen | |
| No fake accuracy numbers | DONE | Model card says "Not measured" | | |

Honest limit to carry forward: public stress datasets are mostly **laboratory** recordings from chest or wrist sensors of volunteers. A model trained on them can look good on those people and still be weak on a consumer band in daily life. A good score there is **not** proof for this product. Real validation needs consented data from the intended users and bands.

## 5. Professional dashboard

| Requirement | State | Note |
|---|---|---|
| Live heart rate | PARTLY | Number during a band session; no live chart |
| HRV monitoring | **MISSING** | Stored, not shown over time |
| Stress indicator 0 to 100 | DONE | Gauge |
| Personal baseline | PARTLY | Computed inside the engine; not shown |
| Daily trends | DONE | Trend chart in the result |
| Weekly and monthly analytics | **MISSING** | |
| Measurement history | **MISSING** | API exists, no screen |
| Device connection status | PARTLY | Band state text |
| Signal quality | PARTLY | Per-minute quality is stored; not charted |
| AI explanation | DONE | Per-signal list |
| Data collection status | PARTLY | Counts shown |
| Downloadable reports | **MISSING** | `reports` table has no writer |
| Premium look, accessible colours, responsive | PARTLY | Responsive and contrast-tested (`contrast.test.mjs`); not audited with a screen reader or scanner |

## 6. Admin panel

| Requirement | State |
|---|---|
| Admin screen | **MISSING** (the API for organisations, people and audit logs exists; no screen) |
| Total and active users, connected devices | **MISSING** (no counting endpoints) |
| System, API and AI-engine health | PARTLY (health endpoints exist; no panel) |
| Error monitoring | **MISSING** |
| User account management, suspend and reactivate | API ONLY |
| Consent management | **MISSING**, and **must show counts only, never one person's choices without a reason** |
| Security audit logs | API ONLY |
| Model version information | **MISSING** (table exists) |
| Administrators must not read wellness readings | **DONE and enforced by the database** |
| "Explicitly authorized and documented purpose" access | **MISSING and deliberately not built.** Recommendation: do not build any read access to readings; use a written break-glass procedure instead (roadmap Phase 6) |

## 7. Backend and API

| Requirement | State |
|---|---|
| Clean REST, validation, authentication filter, error handling | DONE |
| Rate limiting | PARTLY (sign-in endpoints only, in one server's memory) |
| API documentation | DONE, but public with no switch |
| Database indexing, migrations | DONE (V1 to V7, 27 index statements); no query-plan check |
| Background processing | PARTLY (daily retention job only) |
| Structured logging | PARTLY (request id in every line; plain text, not JSON) |
| Health checks | DONE |
| **Automated backup and restore** | **MISSING** |
| Compatibility with existing APIs | Required: every new change must keep the 45 endpoints working |

## 8. Security and privacy

See `SECURITY_AUDIT.md`. In short: **missing** are encryption by us (field-level), MFA, consent-notice text, user deletion and export, backup security, and the DPDP documents. **Present** are Argon2id, tokens, parameterised SQL, no HTML injection on the screen, CORS, audit log, consent withdrawal.

## 9. Testing and quality

| Requirement | State |
|---|---|
| Authentication, permissions, API, database, AI analysis, security | DONE (494 tests) |
| Bluetooth connection, disconnection, invalid data, missing readings | DONE with a **fake band** only |
| Frontend workflows | PARTLY (unit tests of the pieces plus manual browser runs; **no stored end-to-end suite**) |
| Mobile responsiveness | PARTLY (checked by hand at 390 px; no automated test) |
| Hardware tests | **MISSING** |
| Load tests, accessibility scan, dependency scan | **MISSING** |

## 10. Deployment and production

| Requirement | State |
|---|---|
| Development environment | DONE (Docker Compose for the database, documents) |
| Staging and production environments | **MISSING** (only one live "test" copy per part) |
| Environment variable configuration | DONE (no secret in the repository) |
| Backup automation, monitoring and alerting, error tracking | **MISSING** |
| CI/CD pipeline | **MISSING** (no `.github/`) |
| Deployment guide | DONE for the test copies |
| Rollback strategy, disaster-recovery plan | **MISSING** |
| "Do not deploy breaking changes without approval" | Followed: every push and deploy has needed your yes |

## 12. Final deliverables checklist

| Deliverable | State |
|---|---|
| 1. Source-code improvements | In progress after approval |
| 2. Professional frontend | PARTLY |
| 3. Secure backend | PARTLY (strong base, gaps above) |
| 4. Real BLE integration | FAKE-BAND ONLY |
| 5. AI/ML training and evaluation pipeline | **MISSING** |
| 6. Admin dashboard | **MISSING** |
| 7. Database schema and migrations | DONE (extend as needed) |
| 8. API documentation | DONE |
| 9. Automated test suite | DONE (extend as needed) |
| 10. Security documentation | DONE (grow with each phase) |
| 11. Deployment guide | PARTLY |
| 12. Production-readiness report | **Not possible yet**: it needs evidence that does not exist (see roadmap Phase 8) |
