# StressGuard AI Enterprise

A platform for **voluntary, consent-based stress monitoring** for individuals and organisations. It is built in phases. **Today the backend core (Phase 3), the database and API for personal wellness data (Phase 5) and a first, transparent version of the AI engine (Phase 4) exist, and since 2026-12-26 the backend can ask the engine about a person's own summaries (on their request, with two consents). Since 2026-12-27 a small web screen (`web/`) lets a person try this whole path with made-up data on a free test copy.**

> **Not a medical device.** StressGuard does not diagnose any condition and must never be used to make decisions about employment, pay or discipline. Stress estimates (in later phases) are wellness indicators only.

## Status: honest summary

| Area | State |
|---|---|
| Backend core (accounts, organisations, branches, departments, people, six roles, audit log) | **Built and tested** |
| PostgreSQL schema: all 16 tables of the specification, row-level security, nine Flyway migrations (V9, the sleep and mood check-in, was applied to the live database on 2026-12-28 and the live copy is on V9), ER diagram | **Built and tested** (migrations apply to an empty database and upgrade cleanly from version 3) |
| Consent, devices, biometric summaries (validated, paged, filtered), daily retention job | **Built and tested** with made-up data. A real Bluetooth heart-rate band can be read through the web screen (**tested with a fake band only**) |
| One error format, OpenAPI description of all 50 endpoints | **Built and contract-tested** |
| Automated tests | **302 backend tests, all passing** on a real PostgreSQL 16, plus 70 for the AI engine and 391 for the web screen (see `documentation/TESTING.md`) |
| Stress predictions (the analysis result of one person, `POST /analyses`) and the engine's model card | **Written and read by the backend**, private to the person; the result is a wellness indicator, **not a medical measurement** |
| Baselines, recommendations, notifications, reports | tables exist, **nothing writes them yet** (later phases) |
| Web screen (`web/`: sign in, two consents, made-up demo data or your own Bluetooth heart-rate band, analyse, result, saved results; plain HTML, CSS, JavaScript) | **Built and tested** (386 unit tests, browser runs on one browser, a live check). **Newest (pushed as `1dcc082` and deployed live on 2026-12-28: web page and backend; not yet opened live with a person): "real data only"** (the page shows only readings from your own band and values you typed in; made-up demo data is hidden until you switch it on on the Devices and data screen, and the choice is forgotten on reload and sign-out; browser runs 47 of 47 and 16 of 16, `documentation/TESTING.md` 13k) **and a fifth screen "Check-in"** (sleep hours, how well you slept and your mood for one day, typed in by you and labelled `USER_ENTERED`; a grid of the last 28 days; its own consent; browser run 59 of 59, `documentation/TESTING.md` 13j). The design system with a dark and a light theme is **pushed and deployed**. Four screens with a menu (Home, Devices and data, History, Privacy and account; phase U2) are **pushed and deployed** (checked live: signed-out pages, installability and, with one made-up person who was erased again, the signed-in screens, 45 of 45 checks). It can be **installed as an app from Chrome on Android** (tested in Edge only, **not yet on a real phone**). A **test client** for the API: made-up data, or readings of your own heart-rate band (a person can download and erase their data; this is **deployed on the live copy and run there once with a made-up person: 26 of 26 checks, `documentation/TESTING.md` 10c**; no real band has been tried yet). An **overview at the top of Home** (ring, bars, five signal cards drawn only from stored data) is **pushed and deployed** (checked live: files, headers, installability, signed-out pages; the overview itself was opened live once with a made-up person who was erased again; a text-size pass (smallest text 12 px) is pushed and deployed; a right-hand info panel and an in-page notification centre (real events of the visit only, nothing stored or pushed) are pushed and deployed (checked live with one made-up person, 29 of 29, erased again); `documentation/TESTING.md` section 13). Test copy on Vercel (`documentation/DEPLOYMENT.md` section 9) |
| Frontend dashboard (Next.js) of the master plan | not built |
| AI engine, first version (`ai-engine/`: Python, FastAPI, NumPy): personal baseline, 0-100 wellness index with an exact per-signal explanation, anomaly flags, daily trend with one-day forecast, generic rule-based suggestions | **Built and tested** with made-up data (70 tests). It is a **fixed formula, not a trained model**. Its accuracy on people is **not measured**. It stores nothing itself. **The backend calls it** (two consents, only signals, answer checked, test copies on Vercel) |
| Trained models (scikit-learn, XGBoost, PyTorch, SHAP, MLflow) | **not built**: they need labelled data of real people, which does not exist here |
| Wearables, alerts | not built |
| E-mail sending, password reset, MFA | not built |
| Docker image of the backend | **Built and smoke-tested on one PC** (`documentation/TESTING.md` 4b-4e). Two **test copies** exist (one PC with a temporary link; Vercel with a free Neon database), no production hosting (`documentation/DEPLOYMENT.md`) |
| Kubernetes, CI/CD, monitoring | not built |
| Load test, penetration test | **not done** - so no claim about speed, capacity or being "unhackable" |

**What data exists.** The API can store **summaries that a person sends about themselves** (heart rate, HRV, respiration, skin temperature, EDA, steps; one record per time window), each labelled `MEASURED`, `USER_ENTERED`, `SIMULATED` or `UNAVAILABLE`. **The backend computes no stress score itself.** The separate AI engine (`ai-engine/`) computes a wellness index from such summaries; the backend sends it a person's own signals only when that person asks and has given two consents, checks the answer and stores the result for that person only. Personal data is private to the person, even inside their company: an administrator, an HR manager or the platform operator cannot read it (enforced by the database and tested). Group views as aggregates are planned, not built.

The earlier single-page demo (FastAPI + plain JavaScript, synthetic data) lives in its own repository and is unchanged. This repository is a fresh start.

## What the backend can do today

- Register as an individual (own personal space) or create a company (you become its administrator).
- Sign in with a short-lived access token and a rotating refresh token; stolen refresh tokens are detected.
- Invite people, give them one of six roles, suspend and reactivate them, with immediate effect.
- Structure a company with branches and departments.
- A platform operator (Super Admin) manages organisations but **cannot see their people or structure**.
- Every important action is written to an append-only audit log.
- Give or withdraw **consent** for processing your biometric data (the privacy-notice version is tracked; nothing is accepted without consent).
- Register your devices and send **summaries** in validated batches; read them back with filters and paging. Old raw summaries are rolled up into daily summaries and deleted by a daily job (90 days by default).
- Keep a short **sleep and mood note per day** (`PUT /checkins/{day}`, `GET /checkins`, `DELETE /checkins/{day}`; built 2026-12-28, tested locally, deployed live 2026-12-28 with V9, **not yet used live with a person**): values you typed in, labelled `USER_ENTERED`, with their own consent; nothing measures them and the stress analysis does not read them.
- Ask for an **analysis of your own recent summaries** (`POST /analyses`): needs two consents, sends only signals to the AI engine, returns a wellness index with an explanation and a disclaimer, stores it; read it back or delete all your results (`GET` / `DELETE /predictions`). Not enough data gives "not enough data", never an invented number.
- Data of one organisation is **never** visible to another: this is enforced twice (application filters and database row-level security) and tested against every endpoint.

## Technology (verified versions)

Java 21 (Temurin 21.0.13.1), Spring Boot 4.2.1, Spring Security 7.2.1, Hibernate 7.4.18, Flyway 12.11.0, PostgreSQL 16, springdoc OpenAPI 3.3.1, Testcontainers 2.0.5, ArchUnit 1.5.1.

## Folder map

```
stressguard-ai-enterprise/
├── backend/            Spring Boot application
├── ai-engine/          Python AI engine (stateless web service, tests, model card)
├── web/                small web screen for the analysis (static files, tests)
├── database/init/      first-start script of the local development database
├── documentation/      ARCHITECTURE, DATABASE_SCHEMA, SECURITY, API_DOCUMENTATION,
│                       TESTING, INSTALLATION, DEPLOYMENT, CHANGELOG
├── docker-compose.yml  local development database only
├── .env.example        every setting, placeholders only
└── README.md
```

Other folders of the master plan (the Next.js dashboard, services, infrastructure, monitoring, testing, scripts) are **not created yet** on purpose: an empty folder would look like finished work.

## Quick start

Details and troubleshooting: `documentation/INSTALLATION.md`.

```powershell
# 1. run the tests (needs JDK 21, Maven, Docker running)
cd backend
mvn verify

# 2. run the application (after creating .env from .env.example)
cd ..
docker compose --env-file .env up -d
# load .env into the terminal, then:
cd backend
mvn spring-boot:run
# health check: http://localhost:8080/actuator/health   API page: http://localhost:8080/swagger-ui.html
```

## Read before real use

`documentation/SECURITY.md`, section 3, lists what is **not** solved yet. The most important points: e-mail addresses are not verified, there is no password reset and no MFA, a person's stored data cannot yet be exported or erased on request, stored values are not encrypted beyond the disk, devices are not authenticated (a `MEASURED` label is a claim, not proof), there is no privacy-notice text, it must run as a single instance, and TLS must be added in front of it. **Do not collect real people's health-related data with this phase.**

## Documents

| File | Content |
|---|---|
| `documentation/ARCHITECTURE.md` | modules, request path, tenant isolation, decisions |
| `documentation/DATABASE_SCHEMA.md` | the 16 tables with an ER diagram, constraints, row-level security, privileges, retention, roles |
| `documentation/API_DOCUMENTATION.md` | endpoints, permissions, errors, examples |
| `documentation/SECURITY.md` | controls with their tests, **known limits** |
| `documentation/TESTING.md` | what is tested, real results, how isolation was proven, what was not tested |
| `documentation/INSTALLATION.md` | run it and the tests on your computer |
| `documentation/DEPLOYMENT.md` | what a first real deployment needs, how to build the Docker image, the test copy that ran on one PC, the backend test copy on Vercel with a free Neon database, the AI engine test copy on Vercel and the web screen test copy on Vercel (test only, not production) |
| `documentation/CHANGELOG.md` | what changed and what was fixed |
| `documentation/audit/` | the audits and plans: project audit, security audit, roadmap, and for the "StressGuard X" idea (native phone app, camera pulse, smartwatches, fusion): `X_GAP_ANALYSIS.md`, `X_PLATFORM_FACTS.md`, `X_ROADMAP.md`; and for the premium look-and-feel request: `UX_AUDIT.md`, `UX_ROADMAP.md`. **Plans, not features**: none of the X modules is built |
| `web/README.md` | the web screen: what it does and does not, security choices and their limits, how to run it and its tests |
| `ai-engine/README.md` | the AI engine: what it does, what it does not, how to run it, status against the master prompt |
| `ai-engine/docs/MODEL_CARD.md` | the model card: method, intended use, what was and was not checked, limits |

## Roadmap (agreed order)

Phase 3 backend core (done) -> Phase 5 database and API (done) -> **Phase 4 AI engine (first version done and connected to the backend, this state; next: trained models once real labelled data exists)** -> Phase 2 professional UI and dashboard (a first small web screen exists, `web/`; the real dashboard does not) -> Phase 6 wearable integration -> Phase 7 enterprise administration -> Phase 8 security and privacy (MFA, encryption, rate limits per person, erasure and export, threat model, scans) -> Phase 9 automated testing and performance -> Phase 10 cloud and on-premise deployment. The order may change when the facts change. (Phase numbers follow the master prompt.)

## Rules this project follows

- No fake success messages, no hard-coded predictions, no dummy APIs, no unfinished buttons.
- No secret is committed. The application refuses to start without its secrets.
- Data is always labelled as measured, user-entered, simulated, or unavailable. Demo data will say "demo".
- No capacity or "enterprise-grade" claim before it is measured.

## Licence

MIT. See the `LICENSE` file. The licence covers the code and documents only. It is not a promise that the software is safe or legal to use with real people's data. Read `documentation/SECURITY.md` (the limits list) first.
