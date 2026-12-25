# Deployment (Phase 3)

**Honest status:** in this phase only a **local development database** is provided (`docker-compose.yml`). There is **no** Dockerfile for the backend, no Kubernetes manifests, no Nginx configuration, no CI/CD pipeline and no monitoring stack yet. Those belong to phases 9 and 10 of the plan. This page lists what a first real deployment of the Phase 3 backend must do, so nothing is forgotten.

Nothing from this repository has been deployed anywhere. The hosting decision (budget, provider) is still open; the working assumption is "local first".

## 1. What exists

| File | Purpose |
|---|---|
| `docker-compose.yml` | PostgreSQL 16 for local development, published on `127.0.0.1` only |
| `database/init/01_roles.sh` | creates the restricted application login role when the local database is first created |
| `.env.example` | every setting, placeholders only |
| `backend/src/main/resources/application.yml` | all settings come from environment variables |

The backend jar has **not** been built or run as a packaged artifact in this phase. It has been started from compiled classes (see `TESTING.md`, "Smoke test"). The Maven project does contain the Spring Boot packaging plugin; building and running the jar still needs to be tried and documented.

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

- [ ] Start the application once: Flyway applies `V1`-`V3` as the owner. Check that it finished without errors.
- [ ] Verify as the application role that without a tenant context `select count(*) from users` returns `0` and that `delete from users` is refused (the smoke test in `TESTING.md` shows how).
- [ ] Backups and a restore test. None are provided.

### Application settings (environment variables, see `.env.example`)

- [ ] `STRESSGUARD_JWT_SECRET`: at least 32 random characters, unique for this environment, stored in a secret store.
- [ ] `STRESSGUARD_DB_URL`, `..._OWNER_USER/_PASSWORD`, `..._APP_USER/_PASSWORD`.
- [ ] `STRESSGUARD_EXPOSE_ACTIVATION_TOKEN=false` (the default).
- [ ] `STRESSGUARD_CORS_ORIGINS`: only the exact web origins that need the API.
- [ ] First Super Admin: set `STRESSGUARD_BOOTSTRAP_ADMIN_EMAIL` and `..._PASSWORD`, start once, **then remove the password** from the environment.
- [ ] `PORT` if 8080 is taken.

### In front of the application

- [ ] A reverse proxy with **TLS** and HSTS. The application speaks plain HTTP.
- [ ] Configure trusted forwarded headers in the proxy **and** in the application together, otherwise every client appears to have the proxy's address (rate limit and audit log are affected).
- [ ] Block `/v3/api-docs` and `/swagger-ui*` from the public internet (there is no switch in the application yet).
- [ ] Only `/actuator/health` and `/actuator/info` exist. Use `/actuator/health` for the load balancer check.

### Operation

- [ ] **Exactly one instance** of the backend until the rate limiter is moved to a shared store.
- [ ] Logs contain a request id (`X-Request-Id`) per request; ship them somewhere.
- [ ] No metrics, dashboards or alerting exist yet.

## 3. What is deliberately missing

Dockerfile and image build, Kubernetes manifests, Nginx config, GitHub Actions, Prometheus/Grafana, TimescaleDB, Redis, MinIO, secrets management, backup automation, blue/green or rolling deployment. Do not claim any of these exist.
