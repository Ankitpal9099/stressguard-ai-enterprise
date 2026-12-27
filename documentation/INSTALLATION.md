# Installation (backend only, Phase 3 and Phase 5)

This page gets the backend running on your own computer, and shows how to run the tests. There is no frontend or AI engine yet.

## 1. What you need

| Tool | Version | Why |
|---|---|---|
| JDK | **21** (tested with Eclipse Temurin 21.0.13.1) | the backend is built for Java 21 |
| Maven | 3.9 or newer | builds and tests (there is no Maven wrapper in the repository yet) |
| Docker Desktop (or Docker Engine) with Compose v2 | any recent | the local database, and the automated tests |
| Free ports | 5432 (database), 8080 (backend) | change them with `STRESSGUARD_DB_PORT` and `PORT` if taken |

Check:

```powershell
java -version
mvn -version
docker compose version
```

`mvn -version` must show Java **21**. If it shows another version, set `JAVA_HOME` to a JDK 21 folder for the current terminal:

```powershell
$env:JAVA_HOME = "C:\path\to\jdk-21"
$env:Path = "$env:JAVA_HOME\bin;$env:Path"
```

## 2. Run the tests (no setup needed except Docker)

The tests start their **own** throw-away PostgreSQL 16 container with Testcontainers and use test-only passwords that exist only inside that container. They do not touch your `.env` or any database you run yourself.

```powershell
cd backend
mvn verify
```

- The first run downloads the Maven libraries and the Docker image `postgres:16-alpine` (about 435 MB on disk) and a small helper image (`testcontainers/ryuk`, about 1 MB). Later runs reuse them.
- Expect 284 tests. On the development PC, with the libraries and image already downloaded, the full run took about one and a quarter minutes (1 min 14 s in the last measured run; your time will differ). Every number in `TESTING.md` is from real runs.
- If Docker is not running, the database tests fail with a clear Testcontainers message. The tests that need no database (43) still run.

Windows tip: very long folder paths can break the Maven or Python tools. Keep the project in a short path such as `C:\dev\stressguard`.

## 3. Run the backend locally

### 3.1 Create your settings

```powershell
Copy-Item .env.example .env
```

Open `.env` and set at least:

- `STRESSGUARD_DB_OWNER_PASSWORD` and `STRESSGUARD_DB_APP_PASSWORD` (two **different** passwords)
- `STRESSGUARD_JWT_SECRET` (32 or more random characters)

Make a random secret in PowerShell 5.1:

```powershell
$b = New-Object byte[] 48; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); [Convert]::ToBase64String($b)
```

Optional for the first start: `STRESSGUARD_BOOTSTRAP_ADMIN_EMAIL` and `STRESSGUARD_BOOTSTRAP_ADMIN_PASSWORD` to create the first Super Admin. Set `STRESSGUARD_EXPOSE_ACTIVATION_TOKEN=true` **only** on your own computer if you want to try invitations (there is no mail module).

`.env` is ignored by git. Never commit it.

### 3.2 Start the database

```powershell
docker compose --env-file .env up -d
docker compose ps
```

Wait until the container shows `healthy`. The first start also runs `database/init/01_roles.sh`, which creates the restricted application login role. That script runs **only when the data volume is empty**. If you change a password in `.env` later, remove the volume with `docker compose down -v` (this deletes the local database) and start again.

### 3.3 Start the backend

Spring Boot does not read `.env` by itself. Load it into the terminal first, then start the application. In PowerShell:

```powershell
Get-Content .env | Where-Object { $_ -match '^\s*[A-Za-z_][A-Za-z0-9_]*=' } | ForEach-Object {
    $name, $value = $_ -split '=', 2
    Set-Item -Path "Env:$($name.Trim())" -Value $value.Trim()
}
cd backend
mvn spring-boot:run
```

On start the application: checks its settings, runs the six database migrations as the owner role, connects as the restricted application role, and (if both bootstrap variables are set and no platform organisation exists) creates the first Super Admin. It **refuses to start** when the JWT secret is missing or shorter than 32 characters, and it does that **before** it touches the database.

Optional settings for the daily clean-up of old biometric summaries and the privacy-notice version are listed at the end of `.env.example` (`STRESSGUARD_RETENTION_*`, `STRESSGUARD_PRIVACY_POLICY_VERSION`). The defaults are safe: the job is on, raw summaries are kept 90 days, daily summaries 730 days.

Check that it is alive:

```powershell
Invoke-RestMethod http://localhost:8080/actuator/health
```

Expected answer: `status` is `UP`. Then open `http://localhost:8080/swagger-ui.html` for the interactive API page.

After the first start, **remove `STRESSGUARD_BOOTSTRAP_ADMIN_PASSWORD` from `.env`** and from your terminal session.

## 4. Stop and clean up

```powershell
docker compose down        # stops the database, keeps the data
docker compose down -v     # stops it AND deletes the local database
```

## 5. Troubleshooting

| Problem | Likely cause and fix |
|---|---|
| `Could not find a valid Docker environment` in tests | Docker Desktop is not running. Start it and try again |
| `release version 21 not supported` | Maven uses an older JDK. Set `JAVA_HOME` to JDK 21 |
| The start fails with a configuration error that mentions `stressguard.security.jwt-secret` ("must be at least 32 characters" or a missing value) | `STRESSGUARD_JWT_SECRET` is empty, too short, or not loaded into this terminal (section 3.3) |
| `password authentication failed for user "stressguard_app"` | the app password in your terminal differs from the one used when the volume was first created. `docker compose down -v`, then start again |
| `Address already in use` on 5432 | another PostgreSQL is running. Set `STRESSGUARD_DB_PORT=55432` and also change the port in `STRESSGUARD_DB_URL` |
| Login always answers 401 | wrong password, locked after 5 failures (15 minutes), or the person was never activated. The answer is deliberately identical for all of these |
| Many requests answer 429 | rate limit of the sign-in endpoints; wait for the `Retry-After` seconds |
| Path or file errors on Windows | the folder path is too long; move the project to a shorter path |
