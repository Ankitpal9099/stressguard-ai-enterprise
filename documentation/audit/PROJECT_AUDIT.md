# Project audit

Date: 2026-12-27. Written before any change for the "industry-level platform" master prompt.
Companion files in this folder: `EXISTING_FEATURES.md`, `MISSING_FEATURES.md`, `SECURITY_AUDIT.md`, `IMPLEMENTATION_ROADMAP.md`.

> StressGuard is a **wellness indicator**, not a medical device. Nothing here is a diagnosis. Nothing here is a claim of medical accuracy.

## 0. How this audit was done (and its limits)

**What I did**

- Read the repository layout, the backend security code, the database migrations, the AI engine's rules and model card, the web screen's code, and the existing documents.
- Counted files, lines, endpoints, tables, policies and indexes from the files themselves.
- **Ran every automatic test suite again today** (section 4). Nothing in this audit about test results is copied from older notes.
- Called the three live test copies today (section 5).
- Scanned all tracked files and the whole git history for secret-like text (section 9).

**What I did not do**

- I did not read every one of the 138 Java files line by line. I read the parts that decide security and data privacy (sign-in, tokens, passwords, roles, consent, the database rules) and I relied on the tests for the rest.
- No penetration test, no load test, no dependency-vulnerability scan, no accessibility scanner, no test with a real band. These need either a download that needs your approval, someone else, or hardware (see `SECURITY_AUDIT.md` section 5).

**State of the code audited**

- GitHub (`main`) is at commit `4e68aab`.
- This PC has **20 uncommitted file changes**: the Bluetooth-band step (new `web/js/band.js`, `web/js/ble.js`, their tests, and edited docs). The same version is **deployed live**, but it is **not on GitHub yet**. This audit covers the version on this PC.

## 1. What the project is

| Part | Language and framework | What it does | Live test copy |
|---|---|---|---|
| Backend (`backend/`) | Java 21, Spring Boot, PostgreSQL 16, Flyway | Accounts, organisations, roles, consent, devices, stored readings, calls the engine, stored results, audit log | `https://stressguard-api.vercel.app` (Neon database) |
| AI engine (`ai-engine/`) | Python, FastAPI | Takes a person's own summaries and returns a 0 to 100 wellness index with an explanation | `https://stressguard-ai-engine.vercel.app` |
| Web screen (`web/`) | Plain HTML, CSS and JavaScript, no framework, no build step | Sign up and in, consents, Bluetooth band or demo data, analyse, result, installable on a phone | `https://stressguard-web-woad.vercel.app` |

There is also an older, separate demo called **Stress Detector** (its own repository). It is not part of this audit. One fact from it matters here: on 2026-12-25 the owner checked it on a real Pixel 7a with a real Bluetooth heart-rate band, and it connected and showed a reading. That supports the idea that this phone and band work with Chrome's Bluetooth. It is **not** a test of StressGuard's own band code.

How the pieces talk:

```
Phone or computer (web screen)
   |  HTTPS, bearer token (no cookies)
   v
Backend  ----- Row-Level Security -----> PostgreSQL
   |  HTTPS + shared key (X-Api-Key), only after TWO consents
   v
AI engine (stores nothing, answers once)
```

## 2. Size, counted today

| Area | Files | Lines | Notes |
|---|---|---|---|
| Backend main code | 101 Java files | 6,390 | 9 modules: analysis, audit, auth, biometrics, consent, devices, orgs, users, shared |
| Backend tests | 37 Java files | 6,034 | about as much test code as real code |
| Database migrations | 7 (V1 to V7) | | 20 tables, 30 row-level-security policies, 27 index statements |
| AI engine | 11 Python modules + 5 test files | about 1,960 in total | pinned library versions |
| Web screen | 10 JavaScript files, 1 CSS, 1 HTML | 2,431 | no third-party library at all |
| Documents | 8 in `documentation/` + 3 README + 1 model card | about 2,500 | |
| Tracked in git | 230 files | | 20 commits |

Endpoints: **45** (auth 7, devices 5, consents 2, biometrics 3, analyses 1, predictions 2, audit 2, users 7, branches 5, departments 5, organisation and platform 6).

## 3. Roles

`SUPER_ADMIN`, `ORG_ADMIN`, `HR_MANAGER`, `BRANCH_MANAGER`, `EMPLOYEE`, `INDIVIDUAL`.
Only the person themselves can read their own devices, consent and readings. This is enforced twice: in the service code and by the database (row-level security, composite foreign keys, column privileges). No role, including the platform operator, has a permission to read another person's readings.

## 4. Test evidence, run again today (2026-12-27)

| Suite | Command | Result |
|---|---|---|
| Backend | `mvn -o -B verify` against a real PostgreSQL 16 in Docker | **256 tests, 0 failures, 0 errors, 0 skipped. BUILD SUCCESS in 1 min 36 s** |
| AI engine | `python -m pytest` | **70 passed** in 5.5 s |
| Web screen | `node --test test/` | **168 passed, 0 failed** |
| Total | | **494 automatic tests, all passing** |

The backend log contains the words "APPLICATION FAILED TO START". These come from `StartOrderTest`, which starts the application with a missing secret **on purpose** to prove that it refuses to start before touching the database. They are expected.

What these tests prove: the code does what the documents say, on the cases the tests cover. Earlier, on purpose-made breaks of the code (mutation checks, documented in `TESTING.md`), the matching tests failed each time.

What these tests do **not** prove:

- Anything with a **real band, a real phone, or real people**.
- Behaviour under load, over days, or under attack.
- That the engine's number means anything for a real person.

## 5. The live test copies, checked today

| Copy | Check | Result |
|---|---|---|
| Web | `GET /` | 200 in 0.12 s |
| Engine | `GET /health` | 200 in 1.9 s, `status UP`, model `personal-baseline-deviation 1.0.0` |
| Backend | `GET /actuator/health` | 200 in **18.1 s** (cold start on the free plan), `status UP` |
| Backend | `GET /api/v1/biometrics` without a token | **401** (private data needs a login) |
| Backend | security headers | HSTS (2 years), `nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Cache-Control: no-store` all present |
| Backend | `GET /swagger-ui.html` | **302 (public)**: the API description is open to anyone (finding SA-06) |
| Web | files and headers (checked when deployed, today) | new band files served, one content-security-policy header, `Permissions-Policy` has `bluetooth=(self)`, service worker caches 15 files, installable with no errors, private folders (`test/`, `scripts/`) answer 404 |

Free-plan facts that matter: the backend sleeps when idle (first call about 13 to 21 s), and the database is a free Neon database with 3 made-up demo people in it.

## 6. Dummy data, mock APIs, hardcoded values, simulated calculations

Each row is something that looks like a feature or a number but is **not** a real measurement or a validated result. None of it is hidden: all of it is labelled in the code or documents. The new master prompt forbids it in production, so each one has a plan.

| Item | Where | What it really is | Plan |
|---|---|---|---|
| The stress index | `ai-engine/stressguard_ai/scoring.py`, `config.py` | A **fixed formula**. Weights (HRV 0.30, HR 0.25, EDA 0.20, respiration 0.15, skin temperature 0.10), the logistic slope and the cut-offs 33 and 66 are **design choices, not fitted to any data**. Accuracy is **not measured**. The model card says so. | Replace with an evaluated model (Phase 4). Until then keep the honest label. |
| Demo data generator | `web/js/demo.js` | Makes up a person's summaries in the browser. Stored as `SIMULATED` from a `SIMULATOR` device; the database refuses to let a simulator make `MEASURED` data. | Keep for tests and demos; hide behind a setting in a production build (Phase 5). |
| Live demo people | Neon database | 3 made-up accounts (`@example.test`). The API cannot delete them. | Remove with the deletion feature (Phase 1). |
| Suggestions text | `ai-engine/stressguard_ai/recommendations.py` | Fixed sentences picked by rules. No numbers, no medical advice, a HIGH result always points to a professional. | Keep, but review wording with a qualified person. |
| "Forecast" of the next day | `ai-engine/stressguard_ai/trend.py` | A straight-line extrapolation of the person's own past (Theil-Sen slope). Can be wrong. | Keep labelled `ESTIMATED` (Phase 3). |
| Activation token switch | `STRESSGUARD_EXPOSE_ACTIVATION_TOKEN` | Development-only setting that returns an invitation token in the API answer because there is no e-mail module. | Disappears when e-mail exists (Phase 2). |
| Retention periods 90 and 730 days | `application.yml` | Our defaults, not legal advice. | Decide with a privacy officer (Phase 7). |

I did **not** find: hardcoded passwords or keys, a fake "success" message, an endpoint that returns canned data, or a prediction made up in the backend. When the engine is down the analysis fails; it does not fall back to an invented number (checked by tests).

## 7. Features whose database exists but whose function does not

The new prompt's rule is: never assume a feature works because something for it exists. These exist only as empty structure:

| Table or folder | State |
|---|---|
| `user_baselines`, `wellness_recommendations`, `notifications`, `reports` | Tables, policies and tests exist. **The application cannot write to them.** (`SECURITY.md` item 34) |
| One-time token purpose `PASSWORD_RESET` | Allowed by a database rule. **No code uses it.** |
| `frontend/`, `infrastructure/`, `monitoring/`, `deployment/`, `scripts/`, `services/`, `testing/` | **Empty folders on this PC.** Git does not store empty folders, so they are not on GitHub. They are leftovers of the first plan. Remove them or fill them. |
| `render.yaml` | A Render Blueprint. **Never applied**; Render was left because of a leftover paid database (only you can delete it). |

## 8. Performance and scale

Measured today: web 0.12 s, engine 1.9 s, backend 18.1 s cold.
**Never measured:** speed of the ingestion and analysis endpoints under load, size of lists on big tables, the retention statement on big data. Several design choices will matter once there is load:

- The rate limiter is in one server's memory (`SECURITY.md` item 11).
- A single analysis sends up to 12,000 summaries to the engine.
- The connection pool is 10.
- 27 index statements exist; nobody has checked query plans on large data.

**No claim about speed, capacity or scalability can be made.**

## 9. Repository hygiene

- Secret scan of all tracked files and of the **whole git history**: no private key, no token, no cloud key. Two files contain the text `user:password@host:port/name` as a **placeholder** in documentation. Only `.env.example` is tracked; `.env` and `.env.*` are ignored.
- Reproducible builds: the engine's libraries are pinned to exact versions; the backend uses Spring Boot's managed versions.
- **No CI pipeline** (`.github/` does not exist). Nothing runs the 494 tests when code changes.
- No automatic dependency-vulnerability scan. (Library versions look current for this date, but "looks current" is not a scan.)

## 10. Label vocabulary: the new prompt versus what exists

The new prompt wants `MEASURED`, `ESTIMATED`, `MISSING`. The project stores four labels: `MEASURED`, `USER_ENTERED`, `SIMULATED`, `UNAVAILABLE`.

Proposal (decided in Phase 3, no data migration needed):

| New prompt | Stored today | Meaning |
|---|---|---|
| MEASURED | `MEASURED` | From a real sensor of the person |
| ESTIMATED | (derived, not a stored label) | Calculated or inferred: the index, baselines, trend, forecast, any gap-filling. The API and the screen would label every derived number `ESTIMATED` |
| MISSING | `UNAVAILABLE` or no value | No data. The screen says so. Nothing is filled in |
| (kept) | `USER_ENTERED`, `SIMULATED` | Typed in by the person; made-up for tests. Never shown as real |

## 11. What cannot be done from this computer

- Test with other bands or phones: **I have no hardware here.** Any claim about a device needs a test session on your phone and band.
- Legal review (DPDP Act): I can prepare a checklist; **a qualified lawyer must decide**.
- Send e-mail (OTP, reset): needs an e-mail service account.
- Train and validate a model: needs labelled data of real people (see roadmap).
- An outside security test: someone else must do it.

## 12. Conclusion

- The **foundation is solid and honest**: strong password hashing, short tokens, rotation, row-level security, an append-only audit log, a consent gate before analysis, labelled data, and 494 passing tests.
- It is **not** a production platform for real users yet. The biggest gaps are: no way to delete or export a person's data, no e-mail verification or password reset, no privacy notice, no encryption by us, no backups, no CI, a stress formula that nobody has validated, and no test with real people.
- Because real readings **can already be stored** on the public test copy and **cannot be deleted**, the first work should be the **data rights** (delete and export), not new screens. See `IMPLEMENTATION_ROADMAP.md`.
