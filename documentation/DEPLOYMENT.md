# Deployment (Phase 3 and Phase 5; the AI engine test copy is section 7; connecting the two is section 8; the web screen is section 9)

**Honest status:** a **local development database** (`docker-compose.yml`) and a **Dockerfile for the backend** (`backend/Dockerfile`, tested once on one PC, see `TESTING.md` section 4b) are provided. There are **no** Kubernetes manifests, no Nginx configuration, no CI/CD pipeline and no monitoring stack yet. Those belong to phases 9 and 10 of the plan. This page lists what a first real deployment of the backend must do, so nothing is forgotten. **The backend now holds a person's health-related summaries (Phase 5): do not deploy it for real people before the points marked "before real users" in `SECURITY.md` are solved.**

**There is no production hosting.** What exists since 2026-12-26 are three **test copies**: the backend on one PC with a temporary public link (section 5), the backend on **Vercel with a free Neon database** (section 6, `https://stressguard-api.vercel.app`), and the **AI engine on Vercel** (section 7, `https://stressguard-ai-engine.vercel.app`; since 2026-12-26 the backend copy calls it, section 8). A Render Blueprint exists but was **never applied** (section 4). The hosting decision for real use (budget, provider, region, backup) is still open. **No real personal data may be put in either test copy.**

## 1. What exists

| File | Purpose |
|---|---|
| `docker-compose.yml` | PostgreSQL 16 for local development, published on `127.0.0.1` only |
| `database/init/01_roles.sh` | creates the restricted application login role when the local database is first created |
| `.env.example` | every setting, placeholders only |
| `backend/src/main/resources/application.yml` | all settings come from environment variables |
| `backend/Dockerfile`, `backend/.dockerignore` | two-stage image: Maven build, then a Java 21 runtime. Non-root user 10001, no secrets or settings inside, health check on `/actuator/health` |
| `backend/docker/entrypoint.sh` | start-up script of the image: builds the JDBC URL from a platform's connection string, and (only when asked) creates the restricted database role. Then starts Java |
| `backend/.vercelignore` | what the Vercel command-line tool must not upload (it does not read `.dockerignore`): `target/`, `.git/`, `.env*`, logs, tests |
| `render.yaml` | Render Blueprint for a **test copy** (database, web service, generated secrets). See section 4 |
| `ai-engine/pyproject.toml`, `ai-engine/.vercelignore`, `ai-engine/Dockerfile` | the AI engine's Vercel entrypoint and dependency list, upload filter, and (never built) container image. See section 7 |

### The Docker image (tested once, locally)

Build (run `mvn verify` first: tests are **not** run inside the image build):

```powershell
docker build -t stressguard-backend:local backend
```

The run that was tested used the throw-away database from `docker-compose.yml` on the same Docker network, a 512 MB memory limit, a read-only root file system, all Linux capabilities dropped and no new privileges. Secrets are handed over by name (`-e NAME`), never written into a command or a file:

```powershell
docker run -d --name stressguard-app --network <compose project>_default `
  --memory 512m --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges:true `
  -p 127.0.0.1:8080:8080 `
  -e STRESSGUARD_DB_URL=jdbc:postgresql://postgres:5432/stressguard `
  -e STRESSGUARD_DB_OWNER_PASSWORD -e STRESSGUARD_DB_APP_PASSWORD -e STRESSGUARD_JWT_SECRET `
  stressguard-backend:local
```

Two optional variables are read by `docker/entrypoint.sh` (both off unless set; with `STRESSGUARD_DB_URL` the image starts exactly as before):

| Variable | Effect |
|---|---|
| `STRESSGUARD_DB_CONNECTION_STRING` | `postgresql://user:password@host:port/name`, the form hosting platforms give. Used only when `STRESSGUARD_DB_URL` is empty: the script takes **host, port and database name** and builds the JDBC URL. The user and password inside the string are **ignored**; they come from `STRESSGUARD_DB_OWNER_*` and `STRESSGUARD_DB_APP_*` |
| `STRESSGUARD_DB_CONNECTION_STRING_VAR=NAME` | for platforms that hand the string over under **their own** variable name (Vercel with a Neon database: `DATABASE_URL_UNPOOLED`). The script reads the connection string from the variable called `NAME`. `NAME` may contain only letters, digits and `_`. Use the **unpooled** (direct) connection: the migrations need a normal session |
| `?sslmode=...` in the string, or `STRESSGUARD_DB_SSLMODE` | `disable`, `allow`, `prefer`, `require`, `verify-ca`, `verify-full`. Used for the JDBC URL and for psql (the variable overrides the string). Neon refuses unencrypted connections. With `require` the traffic is encrypted but the server certificate is **not** checked against a trusted authority. Other options in the string (for example `channel_binding`) are ignored |
| `STRESSGUARD_DB_OWNER_FROM_CONNECTION_STRING=true` | takes `STRESSGUARD_DB_OWNER_USER` and `STRESSGUARD_DB_OWNER_PASSWORD` from the user and password in the connection string. A user or password with `%`-escapes is refused |
| `STRESSGUARD_INIT_APP_ROLE=true` | on every start, connect as the owner, create the restricted role (`STRESSGUARD_DB_APP_USER`, default `stressguard_app`) if it does not exist, and set its attributes (no superuser, no CREATEDB, no CREATEROLE, no BYPASSRLS) and its password to `STRESSGUARD_DB_APP_PASSWORD`. **The owner needs the `CREATEROLE` privilege.** If the database refuses, the script stops and Java is not started |

Measured in the first local run (before the script above existed): healthy after about 12 s, 374 MiB of 512 MiB used after a handful of requests, stopped cleanly by SIGTERM (exit code 143). **Not measured:** memory under load, behaviour on a hosting platform, behind a proxy, or with more than one instance. The image is not published to any registry.

## 2. Checklist for a first real deployment

### Database

- [ ] PostgreSQL 14 or newer (tested on 16). A managed service is recommended.
- [ ] Two roles: an **owner** role that is **not** a superuser (Flyway runs the migrations as this role and the tables belong to it) and the restricted **application** role.
- [ ] Never let the application connect as the owner or any superuser. A superuser bypasses row-level security and the isolation is gone.

```sql
-- as an administrator of the database server (passwords from your secret store, not from this page)
CREATE ROLE stressguard_owner LOGIN PASSWORD '...' NOSUPERUSER NOCREATEDB NOCREATEROLE;
CREATE ROLE stressguard_app   LOGIN PASSWORD '...' NOSUPERUSER NOCREATEDB NOCREATEROLE NOBYPASSRLS;
CREATE DATABASE stressguard OWNER stressguard_owner;
```

- [ ] Start the application once: Flyway applies `V1`-`V9` as the owner (V8 adds the erase-and-export rights; V9 adds the sleep and mood check-in table, the fourth consent purpose and re-creates `erase_person` with the new table. Neither needs a superuser, and `StrictOwnerErasureTest` proves it on a database whose owner is an ordinary role). **The live Neon database is still on V8: V9 runs there only when the backend is redeployed, which needs the owner's separate yes.** Check that it finished without errors. The application now checks its settings **before** it migrates, so a bad secret leaves the database untouched.
- [ ] Take a **backup before every upgrade**: from now on the database holds personal data, and an upgrade is a migration that cannot be undone by the application.
- [ ] Verify as the application role that without a tenant context `select count(*) from users` returns `0` and that `delete from users` is refused (the smoke test in `TESTING.md` shows how).
- [ ] Backups and a restore test. None are provided.

### Application settings (environment variables, see `.env.example`)

- [ ] `STRESSGUARD_JWT_SECRET`: at least 32 random characters, unique for this environment, stored in a secret store.
- [ ] `STRESSGUARD_DB_URL`, `..._OWNER_USER/_PASSWORD`, `..._APP_USER/_PASSWORD`.
- [ ] `STRESSGUARD_EXPOSE_ACTIVATION_TOKEN=false` (the default).
- [ ] `STRESSGUARD_CORS_ORIGINS`: only the exact web origins that need the API.
- [ ] `STRESSGUARD_API_DOCS_ENABLED=false` wherever real people sign up (default `true`): removes `/v3/api-docs` and the Swagger page (they answer 401 without a token, 404 with one).
- [ ] `STRESSGUARD_TRUSTED_PROXY_HOPS` (default `0`): how many proxies sit in front of the application and each add the address they received the connection from to `X-Forwarded-For`. With `0` the header is never read and every caller behind a proxy looks like the proxy. Set it only to a number **you have verified with your host**; a wrong number lets a caller choose their own address (limit 55 in `SECURITY.md`). The right value for Vercel was not verified.
- [ ] `STRESSGUARD_API_REQUESTS_PER_MINUTE` (default 300) and `STRESSGUARD_SENSITIVE_REQUESTS_PER_10_MINUTES` (default 6): per signed-in person, in memory of one instance. The second one covers the data download and the account erasure.
- [ ] The download header `Content-Disposition` is listed as readable for browser pages (CORS), so the web page can use the server's file name.
- [ ] `STRESSGUARD_PRIVACY_POLICY_VERSION`: the version of the privacy notice that people consent to. There is no notice text in this repository: write it with a lawyer first.
- [ ] `STRESSGUARD_RETENTION_RAW_DAYS` (default 90) and `STRESSGUARD_RETENTION_DAILY_SUMMARY_DAYS` (default 730): **decide them with your privacy officer**; they are defaults, not legal advice. Leave `STRESSGUARD_RETENTION_ENABLED` on. The job runs at 03:30 server time (`STRESSGUARD_RETENTION_CRON`).
- [ ] First Super Admin: set `STRESSGUARD_BOOTSTRAP_ADMIN_EMAIL` and `..._PASSWORD`, start once, **then remove the password** from the environment.
- [ ] `PORT` if 8080 is taken.

### In front of the application

- [ ] A reverse proxy with **TLS** and HSTS. The application speaks plain HTTP.
- [ ] Configure trusted forwarded headers in the proxy **and** in the application together, otherwise every client appears to have the proxy's address (rate limit and audit log are affected).
- [ ] Block `/v3/api-docs` and `/swagger-ui*` from the public internet (there is no switch in the application yet).
- [ ] Only `/actuator/health` and `/actuator/info` exist. Use `/actuator/health` for the load balancer check.

### Operation

- [ ] **Exactly one instance** of the backend until the rate limiter is moved to a shared store. (Two instances would both run the retention job; that is safe, the second finds nothing, but it has not been tested.)
- [ ] Watch the audit log for `RETENTION_RUN` (daily) and `RETENTION_FAILED`. A failed run rolls back completely and is repeated the next night; nobody is told automatically, because there is no alerting yet.
- [ ] Database disk: one person sending a summary per minute is about 1,440 rows per day, kept 90 days. Nothing has been load-tested; measure before you promise anything.
- [ ] Logs contain a request id (`X-Request-Id`) per request; ship them somewhere.
- [ ] No metrics, dashboards or alerting exist yet.

## 3. What is deliberately missing

Publishing the image to a registry, image scanning, Kubernetes manifests, Nginx config, GitHub Actions, Prometheus/Grafana, TimescaleDB, Redis, MinIO, secrets management, backup automation, blue/green or rolling deployment. Do not claim any of these exist.

## 4. Render Blueprint (`render.yaml`): written, NEVER applied

`render.yaml` describes one private database, one Docker web service and two secrets generated by Render. **It has not been applied and nothing from it runs.**

- On 2026-12-26 Render's planner refused it: `Additional services & databases will exceed limit of 25`. The workspace already held 25 resources, so the web service did not fit.
- Before this was known, one **empty, paid database** (`stressguard-db`, about $6 a month, Singapore, PostgreSQL 16) was created in Render. It is not used by anything. Delete it in the Render dashboard if Render will not be used (the tools used here cannot delete). A Blueprint object named `stressguard-test-copy` also exists; it holds no resources and costs nothing.
- **Never verified on Render:** that the database user is allowed to create roles (the start-up script needs `CREATEROLE`; if it is refused the container stops with the database's message, tested locally), that Render's connection string has exactly the format the script expects, and that the deploy works at all.

## 5. Test copy on one PC with a temporary public link (what exists now)

A Docker Desktop PC runs the database and the backend image from section 1. A free **Cloudflare quick tunnel** (`cloudflared`, no account) gives it a public `https://...trycloudflare.com` link. The helper scripts and the random secrets are **not in this repository**: they sit in a folder of the PC owner (`.tools\stressguard-live`: `start-live.ps1`, `stop-live.ps1`, `live.env`). `stop-live.ps1` stops everything and keeps the data; `stop-live.ps1 -DeleteData` deletes the data too.

What it is and is not:

- The link is **new at every start** and works only while the PC, Docker and the `cloudflared` program run. It is a test and demo link, not hosting.
- The app listens on `127.0.0.1` of the PC only; the tunnel is the only way in from outside. The traffic passes through Cloudflare's network (Cloudflare ends the HTTPS), so **no real personal data may be sent through it**.
- **Public by design:** the whole API, the OpenAPI description and the Swagger page (known limit: there is no switch to hide them), and **company registration is open to anyone with the link**.
- **No Super Admin exists** (no `STRESSGUARD_BOOTSTRAP_ADMIN_*` was set) and `STRESSGUARD_EXPOSE_ACTIVATION_TOKEN` is `false`, so a person invited by an Org Admin **cannot activate the invitation**: there is no e-mail sending and the token is not shown.
- One instance, 512 MB, no backup, no monitoring, no alerting, no TLS of our own, shared rate limit (known limit 12).

What was checked through the public link (2026-12-26, see `TESTING.md` section 4d): health, HTTPS certificate, OpenAPI and Swagger reachable, protected endpoints refuse without a token (401), a wrong login is refused (401), a weak password is refused (400), and nothing was written to the database.

## 6. Test copy on Vercel with a free Neon database (what exists now, 2026-12-26)

**Link:** `https://stressguard-api.vercel.app`. It is **public**: anyone with the link can use it. Results of the checks: `TESTING.md` section 4f (the first deploy failed; the cause and the fix are written there).

How it is built:

- **Vercel project** `stressguard-api` (Hobby plan, one team). Vercel's **Container Runtime (beta)** builds `backend/Dockerfile` and runs the image as a function. The tool is run **from the `backend` folder**, so no `vercel.json` is needed. The project is **not connected to GitHub**: a push does not deploy. To deploy again: `vercel deploy --prod` in the `backend` folder, after `vercel login` and `vercel link`.
- **Database:** a free **Neon** database `stressguard-db` (PostgreSQL 18.7, US East), created through Vercel's marketplace and connected to the **production** environment only. Neon's own owner login (`neondb_owner`) runs the migrations. The application itself connects as the restricted role `stressguard_app`, which the start-up script creates and checks (section 1, `entrypoint.sh`).
- The Neon integration also adds variables the application **does not use** (S3-style keys, an AI-gateway token, Neon Auth and Data API addresses). They are visible to the running container.

Settings added by hand (production only; **names only**, values are not in this repository; all are stored as secret values in Vercel and cannot be read back):

| Name | Purpose |
|---|---|
| `PORT` | `8080`, the port the application listens on |
| `STRESSGUARD_DB_CONNECTION_STRING_VAR` | the name of the variable holding Neon's direct (unpooled) connection string: `DATABASE_URL_UNPOOLED` |
| `STRESSGUARD_DB_OWNER_FROM_CONNECTION_STRING` | `true`: the owner login is taken from that string |
| `STRESSGUARD_INIT_APP_ROLE` | `true`: the start-up script creates and checks the restricted role |
| `STRESSGUARD_JWT_SECRET` | random, 64 hex characters, made for this copy only |
| `STRESSGUARD_DB_APP_PASSWORD` | random, 64 hex characters, made for this copy only |

Not set on purpose: no Super Admin (`STRESSGUARD_BOOTSTRAP_ADMIN_*`), no `STRESSGUARD_EXPOSE_ACTIVATION_TOKEN`, no `STRESSGUARD_CORS_ORIGINS` (set on 2026-12-27 for the web screen, section 9). As in section 5, an invited person **cannot** activate an invitation (no e-mail sending).

What it is and is not:

- **Cost:** Vercel Hobby and Neon Free, both $0, no card was given. What happens when a free limit is used up (Vercel's Active CPU hours, Neon's 1 GB storage and compute hours) was **not checked**.
- **Cold start:** the first request after a pause took **15.5 s** (measured once; the application itself reports 17.4 s to start). Vercel's documentation says an idle copy is stopped after about 5 minutes; after about 6.5 minutes without a request the next one took **19.2 s** (measured once), and the one after it 0.3 s. Plan for 15 to 20 seconds of waiting after a pause. A scheduled "keep warm" call was **not** set up.
- **Several copies:** Vercel can start several copies of the application at the same moment (three did on the first request). Each is a separate Java process. The rate limit (known limit) is then per copy.
- **Public by design:** the API, the OpenAPI description, the Swagger page (no switch to hide them) and **company registration for anyone**. A stranger could fill the free database or use up the free CPU hours, or trigger the login limit. **Deployment Protection is not on** for the production link.
- Runtime logs on the Hobby plan are kept for only about one hour (from Vercel's documentation, not checked here).
- **No real personal data.** No backup, no monitoring, no alerting, no load test, no restore test. The Neon integration, Hobby terms for a company-named account, and "Container Runtime" beta status are open points before anything beyond a demo.

To take it down: delete the project `stressguard-api` in the Vercel dashboard (Settings, Delete Project) and delete the Neon resource `stressguard-db` (Storage tab). Deleting the resource deletes the database and its data.

## 7. AI engine test copy on Vercel (what exists now, 2026-12-26)

**Link:** `https://stressguard-ai-engine.vercel.app`. It is **public**. Results of the checks: `TESTING.md` section 7f.

How it is built:

- **Vercel project** `stressguard-ai-engine` (Hobby plan, same team as the backend copy), deployed **by hand** from the `ai-engine` folder with `vercel deploy --prod --yes`. Not connected to GitHub: a push does not deploy.
- **Runtime: Vercel's own Python runtime (python3.12), not the Dockerfile.** Vercel's tool saw Python and FastAPI files and chose it by itself. That needed two things: `ai-engine/pyproject.toml` with `[tool.vercel] entrypoint = "stressguard_ai.api:app"`, and the pinned dependencies **inside `pyproject.toml`**, because once that file exists Vercel **ignores `requirements.txt`**. `tests/test_packaging.py` fails if the two lists disagree.
- **How it went:** deploy 1 failed at the build ("No FastAPI entrypoint found"). Deploy 2 built in 6 s but **every request crashed** (`No module named 'fastapi'`, seen in the runtime logs): Vercel had installed nothing. Deploy 3 works.
- **The Dockerfile is not used here and was never built**: the base image `python:3.12-slim` is not on the PC and was not downloaded without asking. It is for other hosting and is untested.

Settings (production; **names only**):

| Name | Purpose |
|---|---|
| `STRESSGUARD_AI_API_KEY` | random, 64 hex characters, stored as a Vercel secret value. **Replaced on 2026-12-26** (section 8). The new value was made in memory, written to both projects and **not saved anywhere else or printed**; it cannot be read back and nobody holds it. The first key was lost the same way |
| `PORT` | `8080`, added by mistake: the Python runtime does not use it. Vercel's tool will not remove it without a human's approval (harmless) |

What is public: `/health`, `/v1/model`, `/docs`, `/openapi.json`. `POST /v1/analyze` needs the key. The backend copy calls it with the key set in both places (section 8). A new key means setting it in both projects and deploying both again.

What it is and is not:

- It has **no database and stores nothing.** The runtime logs hold only a request id, the number of records and the status (checked in the real logs: no measured values, no key).
- **No real personal data may be sent to it.** The backend copy checks two consents before it sends anything, but the engine's accuracy on people is unknown and this is a test copy.
- **Cost:** Vercel Hobby, $0, no card. What happens when a free limit is used up was **not checked**.
- **Cold start and speed:** see `TESTING.md` 7f (measured once). A scheduled "keep warm" call was not set up.
- **No rate limit.** Anyone can send requests with wrong keys and use up free CPU hours (a 256-bit key cannot be guessed). No load test. Hobby terms for a company-named account were not read.

To take it down: delete the project `stressguard-ai-engine` in the Vercel dashboard (Settings, Delete Project). There is nothing else to delete. (The backend would then answer every analysis with `503 ANALYSIS_UNAVAILABLE`; nothing else breaks.)

## 8. Connecting the backend to the AI engine (done on the test copies, 2026-12-26)

The backend calls the engine only for `POST /api/v1/analyses` (`ARCHITECTURE.md` section 8.1). Settings of the backend (names only; all optional, but the address and the key come **together**):

| Variable | Meaning | Default |
|---|---|---|
| `STRESSGUARD_AI_ENGINE_URL` | address of the engine, for example `https://stressguard-ai-engine.vercel.app`. **HTTPS is required**; plain `http://` is accepted only for `localhost`, `127.0.0.1` and `[::1]`. No user name, query or fragment in it | empty (analysis answers 503 `ANALYSIS_NOT_CONFIGURED`) |
| `STRESSGUARD_AI_ENGINE_API_KEY` | the engine's `STRESSGUARD_AI_API_KEY`, at least 32 characters. Keep it in the secret store of the platform. It is sent in a header and never logged or printed | empty |
| `STRESSGUARD_AI_ENGINE_CONNECT_TIMEOUT` / `..._READ_TIMEOUT` | ISO-8601 durations | `PT3S` / `PT30S` |
| `STRESSGUARD_AI_ENGINE_MAX_RECORDS` | most summaries sent per analysis (100 to 20000; the newest are kept) | `12000` |
| `STRESSGUARD_ANALYSIS_REQUESTS_PER_MINUTE` | analyses per person per minute (in one instance's memory) | `6` |

The application **refuses to start** with only one of address and key, with a key shorter than 32 characters, or with a non-local `http://` address.

**How the key was set on the two test copies** (no value was ever printed or saved): one command generated a random 64-character key in memory and passed it on standard input to `vercel env update STRESSGUARD_AI_API_KEY` (engine project) and `vercel env add STRESSGUARD_AI_ENGINE_API_KEY` (backend project, secret); `STRESSGUARD_AI_ENGINE_URL` was added as a plain setting. Vercel applies a changed setting only to **new** deployments, so both projects were deployed again by hand (`vercel deploy --prod --yes`, engine first). The engine's new deployment uses the new key; the old value was replaced (not tested: nobody knows the old value to try it). No setting was removed. Results: `TESTING.md` section 8.

**To rotate the key later:** do the same in this order: set the new key on the backend, set it on the engine, deploy the engine, deploy the backend. Between the last two steps analyses answer `502 ANALYSIS_BAD_RESPONSE` (the engine refuses the old key); nothing is stored then.

**On the free Vercel plan** a function that runs too long is cut off by the platform whatever the backend's read time-out says. An analysis of 1,215 summaries took about one second end to end in the live check; **the longest analysis (12,000 summaries) was not tried live**, and the cold start of both services together after a long pause was **not measured** (`TESTING.md` 8e).

**Data on the live test copy from the check:** two made-up demo persons (1,215 and 30 `SIMULATED` summaries on a SIMULATOR device, e-mail addresses ending in `@example.test`) exist in the Neon database. The API has no way to delete an account or summaries, so it stays until the database is deleted or reset. No real person's data was used.

## 9. Web screen test copy on Vercel (what exists now, 2026-12-27)

**Link:** `https://stressguard-web-woad.vercel.app`. It is **public**: anyone with the link can open it, create an account and use it. Vercel chose this address when the project was created (the plain `stressguard-web.vercel.app` was not given; the reason was not checked). Results of the checks: `TESTING.md` section 9.

**Redeployed 2026-12-27 with the new design system (phases U0 and U1; the owner said "Yes, deploy it"):** deployment `stressguard-g3v1gru4e`, same address, by hand with `vercel deploy --prod --yes` from `web/`. Only the web project was touched (backend and engine were not redeployed, no setting was changed). Checked live: all 17 files byte-identical to the local ones (sha256), one CSP header, `bluetooth=(self)`, worker cache `stressguard-shell-v3`, installable, and both themes in headless Edge (`documentation/TESTING.md` 11e). A person with the old page installed gets the new files at the next online visit (the worker is network first and deletes older caches).

**Redeployed 2026-12-27 with the four screens and the menu (phase U2; the owner said "ye live kar do"):** deployment `stressguard-th9tnhfac`, same address, by hand with `vercel deploy --prod --yes` from `web/`. Only the web project was touched (backend and engine not redeployed, no setting changed). Checked live: all 18 files byte-identical to the local ones (sha256), one CSP header with `connect-src` the backend only, `bluetooth=(self)`, worker cache `stressguard-shell-v4` with `js/nav.js`, installable with no errors, and the signed-out pages in headless Edge (8 of 8, both themes, six widths). The signed-in screens were opened on the live copy afterwards with one made-up person, who was erased again: 45 of 45 checks (`documentation/TESTING.md` 12f).

**Redeployed 2026-12-27 with the Home overview (phase U3, first part; the owner said "Push and go live"):** deployment `stressguard-k4eit04rg`, same address, by hand with `vercel deploy --prod --yes` from `web/`. Only the web project was touched (backend and engine not redeployed, no setting changed). Checked live: all 19 files byte-identical to the local ones (sha256), one CSP header with `connect-src` the backend only, `bluetooth=(self)`, worker cache `stressguard-shell-v5` with `js/dash.js`, installable (no installability or manifest errors, worker controls the page), and the signed-out pages in both themes at six widths (8 of 8). The overview itself was opened on the live copy afterwards with one made-up person, who was erased again (10 of 10 checks; see `documentation/TESTING.md` section 13e).

**Redeployed 2026-12-27 with the text-size pass (the owner said "Push and go live"):** deployment `stressguard-4c2zrwy7r`, same address, by hand with `vercel deploy --prod --yes` from `web/`. Only the web project was touched. Checked live: all 19 files byte-identical (sha256), one CSP header with `connect-src` the backend only, `bluetooth=(self)`, worker cache `stressguard-shell-v5` (same list, changed files), installable with no errors, signed-out pages in both themes at six widths (8 of 8), smallest drawn text on the live sign-in page 12 px at 320, 390 and 1440 px (`documentation/TESTING.md` section 13f). The signed-in screens were measured live afterwards with one made-up person, erased again: 13 of 13, smallest text 12 px on all four screens (section 13g).

**Redeployed 2026-12-27 with the info panel and the notification centre (the owner said "Yes, go live" after "Commit and push"):** deployment `stressguard-ojwwsfg3v`, same address, by hand with `vercel deploy --prod --yes` from `web/`. Only the web project was touched (no backend change, no new setting). Checked live: all 21 files byte-identical to the local ones (sha256), cache `stressguard-shell-v6`, headers unchanged (`camera=()`, `microphone=()`, `bluetooth=(self)`), installability errors none, signed-out pages 8 of 8, then one made-up person on the live copy: 29 of 29 checks (`TESTING.md` 13i); the person was erased again (the live server now answers 401 to its sign-in).

How it is built:

- **Vercel project** `stressguard-web` (Hobby plan, same team as the other two). A **static** project: no build, no server code, no function. It was created and deployed **by hand** from the `web` folder (`vercel link`, then `vercel deploy --prod --yes`). It is not connected to GitHub: a push does not deploy.
- `web/.vercelignore` keeps `test/`, `scripts/`, `package.json` and `README.md` out of the upload. Checked on the live site: all of them answer 404; `index.html`, `styles.css`, `config.js`, `js/*` and `icon.svg` answer 200.
- `vercel link` also wrote a `.env.local` file (it holds a short-lived Vercel token) and a local `.gitignore` into the folder. **Both were deleted unread** and were never committed. The `.vercel/` folder is ignored by git.
- `web/vercel.json` adds the security headers to every file: content policy (`default-src 'none'`, scripts and styles only from the same site, `connect-src` only the backend, no framing, no form posting), `X-Frame-Options: DENY`, `nosniff`, `Referrer-Policy: no-referrer`, a strict `Permissions-Policy`, HSTS. All of them were read back from the live answer.

**The backend setting (the one change outside the web folder):**

| Name | Value | Where |
|---|---|---|
| `STRESSGUARD_CORS_ORIGINS` | `https://stressguard-web-woad.vercel.app` (one address, no wildcard) | backend project `stressguard-api`, production only, stored as a plain (non-secret) setting because it is only an address |

Vercel applies a changed setting only to **new** deployments, so the backend was deployed again by hand (`vercel deploy --prod --yes` in `backend`). **No backend source file changed.** The first request after that deploy took 13.2 s (a cold start; measured once). Live check of the result: a browser permission check (preflight) from the web address is answered 200 with that address in `Access-Control-Allow-Origin`; the same check from `https://evil.example` is answered 403.

**If the address ever changes** (a custom domain, a renamed project): change `STRESSGUARD_CORS_ORIGINS` on the backend (several addresses are separated by commas) and deploy the backend again; the web side has the backend address in **two** places that must agree, `web/config.js` and `connect-src` in `web/vercel.json`. Changing only one of them breaks the page.

What it is and is not:

- **Cost:** Vercel Hobby, $0, no card. What happens when a free limit is used up was **not checked**.
- **Public by design.** Open sign-up on the backend (limit 44 in `SECURITY.md`). A stranger could create accounts and fill the free database.
- **Cold start:** after a pause the backend needs 15 to 21 s (sections 6 and 9 of this file and `TESTING.md`); the page shows a "waking up" hint and waits up to 30 s per call. The static files themselves load at once.
- **Real readings are possible.** (Status 2026-12-27: the live backend and page were deployed with the erase-and-export code, `TESTING.md` 10b. A real erasure and download were run once on the live copy with a made-up person, `TESTING.md` 10c.) From 2026-12-27 (later) the page can read a person's own Bluetooth heart-rate band and store the readings as `MEASURED` (limits 51 to 53 in `SECURITY.md`). The deploy changed `Permissions-Policy` to `bluetooth=(self)`. The sign-up text no longer forbids real data; the band step asks for a tick first. There is now erasure and download in the live code, but still no reviewed privacy notice and no backup (limits 20, 26), so treat the live copy as a place for your own readings only.
- No monitoring, no alerting, no analytics, no load test.

**Data on the live test copy from the check:** one more made-up demo person (e-mail address ending in `@example.test`) with 1,065 `SIMULATED` summaries on a SIMULATOR device. The person's one saved result was deleted through the screen. The account and the summaries stay, because the API cannot delete them (limit 44). The database now holds three made-up demo persons in total (section 8 mentions the first two). No real person's data was used.

**Installable app (added later on 2026-12-27, deployed again by hand with `vercel deploy --prod --yes`):** the web project now also serves `manifest.webmanifest`, four PNG icons in `icons/`, `js/pwa.js` and `sw.js`, so Chrome on Android can install it (`web/README.md`, "Install it on a phone"). `web/vercel.json` has two changes for this: the page policy gained `manifest-src 'self'; worker-src 'self'`, and **`/sw.js` has its own rule** (policy `default-src 'none'; connect-src 'self'`, plus `Cache-Control: no-cache`). The later rule replaces the earlier one for the same header: on the live copy `sw.js` answers with **one** policy and the page with one (counted with `curl`). The obsolete `interest-cohort` entry was removed from `Permissions-Policy` (Chrome warned about it on every load). No backend change and no new setting. Results: `TESTING.md` section 9g.

**Band step (added later on 2026-12-27):** the project now also serves `js/band.js` and `js/ble.js` (15 files in the offline list, cache `stressguard-shell-v2`), and the header `Permissions-Policy: bluetooth=(self)`. No backend change and no new setting. Results: `TESTING.md` section 9h.

To take it down: delete the project `stressguard-web` in the Vercel dashboard (Settings, Delete Project). Then remove `STRESSGUARD_CORS_ORIGINS` from the backend project and deploy the backend again (the Vercel tool will not remove a setting without a human's approval; the setting is harmless without the web project, it only names an address that no longer answers).
