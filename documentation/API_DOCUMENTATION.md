# API documentation (Phase 3, Phase 5 and the analysis of Phase 4; the AI engine's own API is at the end)

Base path: `/api/v1`. All bodies are JSON. The machine-readable description (OpenAPI 3) is served by the running application:

- `GET /v3/api-docs` - the OpenAPI document
- `GET /swagger-ui.html` - interactive page (use "Authorize" and paste the access token)

Both are public in this phase (see the limits in `SECURITY.md`).

This API has **50 endpoints** (32 from Phase 3, 10 from Phase 5, 3 for the analysis, 2 for the person's own data rights, 3 for the daily sleep and mood check-in). Three tests keep this document honest: `TenantIsolationTest` lists the endpoints of the running application and fails if one is missing from the isolation checks; `RbacTest` fails if one is missing from the role matrix; `ApiContractTest` fails if an endpoint is missing from the OpenAPI description, or described but not real. The one exception is `POST /auth/change-password`: its answer depends on the password in the body, so it has its own tests in `AuthFlowTest` instead.

## Authentication

Send the access token on every request except the public ones:

```
Authorization: Bearer <accessToken>
```

| Token | Lifetime | Notes |
|---|---|---|
| Access token (JWT, HS256) | 15 minutes | claims: issuer, subject (person id), `org`, `jti`, `iat`, `exp`. **No role, no e-mail, no permissions** |
| Refresh token (opaque, 256 bit) | 7 days, sliding, but never beyond 30 days after login | single use: every refresh returns a new one |

Typical flow: `register` or `login` -> use the access token -> when it expires, `refresh` -> `logout` at the end.

## Public endpoints (no token)

| Method and path | Purpose | Notes |
|---|---|---|
| `POST /auth/register` | Create an account | `accountType` INDIVIDUAL (personal space, role INDIVIDUAL) or ORGANIZATION (new company, you become ORG_ADMIN; `organizationName` required). Returns 201 with tokens |
| `POST /auth/login` | Sign in | 200 with tokens. Wrong password, unknown e-mail, locked, suspended and not-yet-activated all return the same 401 |
| `POST /auth/refresh` | New token pair | The old refresh token stops working. Using an old one again ends the whole session |
| `POST /auth/logout` | End a session | 204, also for unknown tokens |
| `POST /auth/activate` | Finish an invitation | body: `token`, `password`. 204 |

All `POST /auth/**` calls are rate limited per client address and endpoint (default 20 per minute, answer 429 with `Retry-After`).

## Endpoints that need a token

`Permission` is checked on the server from the role stored in the database.

| Method and path | Permission | Allowed roles |
|---|---|---|
| `GET /auth/me` | any signed-in person | all |
| `POST /auth/change-password` | any signed-in person | all |
| `GET /organizations/current` | ORG_READ | all six |
| `PATCH /organizations/current` | ORG_UPDATE | ORG_ADMIN |
| `GET /branches`, `GET /branches/{id}` | BRANCH_READ | ORG_ADMIN, HR_MANAGER, BRANCH_MANAGER, EMPLOYEE |
| `POST /branches`, `PUT /branches/{id}`, `DELETE /branches/{id}` | BRANCH_MANAGE | ORG_ADMIN |
| `GET /departments`, `GET /departments/{id}` | DEPARTMENT_READ | ORG_ADMIN, HR_MANAGER, BRANCH_MANAGER, EMPLOYEE |
| `POST /departments`, `PUT /departments/{id}`, `DELETE /departments/{id}` | DEPARTMENT_MANAGE | ORG_ADMIN |
| `GET /users`, `GET /users/{id}` | USER_READ_ORG or USER_READ_BRANCH | ORG_ADMIN, HR_MANAGER (whole organisation); BRANCH_MANAGER (own branch only) |
| `POST /users` (invite) | USER_CREATE | ORG_ADMIN, HR_MANAGER |
| `PUT /users/{id}` | USER_UPDATE | ORG_ADMIN, HR_MANAGER |
| `PUT /users/{id}/role` | USER_ROLE_ASSIGN | ORG_ADMIN |
| `POST /users/{id}/suspend`, `POST /users/{id}/reactivate` | USER_SUSPEND | ORG_ADMIN |
| `GET /audit-logs` | AUDIT_READ_ORG | ORG_ADMIN |
| `GET /platform/organizations`, `GET /platform/organizations/{id}` | ORG_LIST_ALL | SUPER_ADMIN |
| `POST /platform/organizations/{id}/suspend`, `.../reactivate` | ORG_SUSPEND | SUPER_ADMIN |
| `GET /platform/audit-logs` | AUDIT_READ_ALL | SUPER_ADMIN |
| `GET /consents`, `PUT /consents/{purpose}` | CONSENT_MANAGE_OWN | everybody except SUPER_ADMIN - **your own consent only** |
| `POST /devices`, `GET /devices`, `GET /devices/{id}`, `PUT /devices/{id}`, `POST /devices/{id}/revoke` | DEVICE_MANAGE_OWN | everybody except SUPER_ADMIN - **your own devices only** |
| `POST /biometrics` | BIOMETRIC_WRITE_OWN | everybody except SUPER_ADMIN - sends **your own** summaries |
| `GET /biometrics`, `GET /biometrics/daily` | BIOMETRIC_READ_OWN | everybody except SUPER_ADMIN - reads **your own** summaries |

Business rules on top of the permissions (all tested):

- Roles you may hand out: ORG_ADMIN gives ORG_ADMIN, HR_MANAGER, BRANCH_MANAGER, EMPLOYEE. HR_MANAGER gives EMPLOYEE only. Nobody gives SUPER_ADMIN or INDIVIDUAL. Only COMPANY organisations can invite people. HR_MANAGER can only change EMPLOYEE accounts.
- Nobody can change their own role or suspend themselves (`CANNOT_TARGET_SELF`).
- An organisation always keeps at least one active ORG_ADMIN (`LAST_ADMIN`).
- A BRANCH_MANAGER needs a branch (`BRANCH_REQUIRED`); a department must belong to the person's branch (`BRANCH_DEPARTMENT_MISMATCH`).
- A branch or department that is still referenced cannot be deleted (`IN_USE`).
- Branch and department names are unique per organisation, ignoring case (`NAME_TAKEN`).
- The Super Admin sees organisations and the platform audit log, **never** people, branches or departments, and has no consent, devices or biometric summaries.
- **Personal wellness data is private to the person, inside the company too.** An Org Admin, an HR manager or a branch manager gets *their own* devices and summaries from these endpoints and nothing of anybody else's. There is no parameter that changes that: a `userId` or `orgId` in a request is ignored, the person always comes from the sign-in. The database enforces the same (see `DATABASE_SCHEMA.md`).

## Consent, devices and biometric summaries (Phase 5)

### What is stored, and what is not

A device (or the person) sends **one summary per window**, normally one minute. Raw sensor streams are not stored. Every record carries a `source`, and the four values are never mixed up:

| `source` | Meaning | Needs |
|---|---|---|
| `MEASURED` | a real device measured it | `deviceId` of an active device that is not a SIMULATOR, `qualityScore`, at least one value |
| `SIMULATED` | demo data from a simulator | `deviceId` of an active SIMULATOR device, `qualityScore`, at least one value |
| `USER_ENTERED` | the person typed it in | **no** `deviceId`, at least one value |
| `UNAVAILABLE` | a gap, recorded as a gap | no values, no `qualityScore` (a `deviceId` is optional) |

Nothing here is a medical measurement. The values are what the device reported; the API does not interpret them.

### Consent

Biometric summaries are only accepted from a person who gave consent for the purpose `BIOMETRIC_PROCESSING`. An analysis needs that consent **and** `STRESS_ANALYSIS`. Purposes: `BIOMETRIC_PROCESSING`, `STRESS_ANALYSIS` (sending a person's own signals to the analysis service and keeping the result), `AGGREGATE_SHARING` (for group views, Phase 7).

- `GET /consents` returns one entry per purpose and the `currentPolicyVersion`. A purpose never answered shows `granted: false`.
- `PUT /consents/{purpose}` with `{ "granted": true, "policyVersion": "1" }`. The version must be the current one (otherwise 409 `POLICY_VERSION_MISMATCH`: show the person the current notice and ask again). Every change is a **new** row in an append-only log; saying the same thing twice writes nothing.
- A consent given for an older notice stops counting (`renewalNeeded: true`) until the person answers again.
- Without effective consent, `POST /biometrics` answers 403 `CONSENT_REQUIRED` and stores nothing. Withdrawing stops new data at once. What was stored before is not deleted by a withdrawal (erasure and export are Phase 8).

### Devices

`POST /devices` with `name` (1 to 80 characters), `deviceType` (`BLE_HEART_RATE_BAND`, `SMARTWATCH`, `SMARTPHONE`, `SIMULATOR`) and optional `manufacturer`, `model`. The answer has `simulated: true` for a SIMULATOR. An active device name is unique per person (409 `NAME_TAKEN`); revoking frees it. `PUT /devices/{id}` renames; `POST /devices/{id}/revoke` is idempotent; a revoked device cannot be renamed (409 `DEVICE_REVOKED`) and its data cannot be sent any more. `GET /devices` takes `status`, `type`, `page`, `size`. An id that is not yours answers 404, exactly like an id that does not exist.

### Sending summaries: `POST /biometrics`

```json
{ "records": [
  { "recordedAt": "2026-12-25T10:00:00Z", "source": "MEASURED", "deviceId": "6f1c...",
    "windowSeconds": 60, "heartRateBpm": 72, "hrvRmssdMs": 41.5, "respirationRateBpm": 14.2,
    "skinTemperatureC": 33.7, "edaMicrosiemens": 3.25, "steps": 12, "qualityScore": 0.9 },
  { "recordedAt": "2026-12-25T10:05:00Z", "source": "USER_ENTERED", "heartRateBpm": 80 }
] }
```

Answer: `{ "received": 2, "accepted": 2, "duplicates": 0 }`.

| Rule | Detail |
|---|---|
| Size | 1 to 1000 records per request |
| All or nothing | one invalid record rejects the whole request (400 `VALIDATION_FAILED`) and **nothing is stored**. The `errors` list names every problem at once, for example `records[2].heartRateBpm` |
| Ranges | heart rate 20-250 bpm; HRV (RMSSD) 0-500 ms; respiration 2-80 per minute; skin temperature 20-45 C; EDA 0-200 microsiemens; steps 0-20000; quality 0-1; window 1-3600 s. Digits are limited too (HRV, respiration, temperature: one decimal; EDA, quality: two) so nothing is silently rounded |
| Time | `recordedAt` is the **start** of the window, ISO-8601 with a zone. Not more than 5 minutes in the future; not older than the oldest day that is still raw (about the retention period, see `DATABASE_SCHEMA.md`); not on a day and source that was already rolled up |
| Devices | only your own, active devices. Someone else's id and an id that does not exist give the same error; your own revoked device gets a clearer one ("belongs to a revoked device") |
| Duplicates | the same device and `recordedAt` as a stored record is skipped, **never overwritten** (first write wins) and counted in `duplicates`. A retry is therefore safe. The same window twice **inside one request** is an error |
| Status | `201` when at least one record was new, `200` when everything was a duplicate |
| Person | taken from the sign-in. `userId` / `orgId` in the request are ignored |
| Audit | one `BIOMETRIC_BATCH_RECEIVED` event with counts. **No value is ever written to the audit log** |

### Reading

- `GET /biometrics?from=&to=&source=&deviceId=&page=&size=` - your raw summaries, newest first. `from` is inclusive, `to` exclusive (ISO date-time); `from` must be before `to`.
- `GET /biometrics/daily?from=&to=&source=&page=&size=` - your daily summaries (what remains after the raw ones expire), newest day first. `from` and `to` are dates (`2026-12-25`), both inclusive.

Both only ever return your own rows, whatever the filters say.

## Analysis (the connection to the AI engine)

Permissions `ANALYSIS_RUN_OWN`, `PREDICTION_READ_OWN`, `PREDICTION_DELETE_OWN`: Org Admin, HR manager, branch manager, employee and individual, **never the Super Admin**. Everything concerns **your own** data only; there is no parameter that names another person. How it works inside: `ARCHITECTURE.md` section 8.1.

### `POST /analyses`

Both fields are optional (the body may be empty): `basis` is `MEASURED` (default: real readings and values you typed in) or `SIMULATED` (demo readings; the two are never mixed), `asOf` is the moment to analyse (default now; not more than 5 minutes ahead, not older than the retention period). Needs consent for `BIOMETRIC_PROCESSING` and `STRESS_ANALYSIS`.

```json
{ "basis": "MEASURED", "asOf": "2026-12-26T10:00:00Z" }
```

| Answer | When |
|---|---|
| `201` | a result was made and stored. `status: "OK"`, `predictionId`, `basis`, `asOf`, `input` (`recordsSent`, `historyTruncated`, `historyDays`, `maxRecords`), `model` (`name`, `version`, `clinicallyValidated`), `prediction` (`stressIndex` 0 to 100, `level` LOW / MODERATE / HIGH, `confidence`, `dataBasis`, `inputRecordCount`, `windowStart`, `windowEnd`, `explanation`), `reasons`, `baselines`, `anomalies`, `trend`, `recommendations`, `dataQuality`, `disclaimer` (the engine's own checked answer, see below) |
| `200` | not enough data: `status: "INSUFFICIENT_DATA"`, `reasons` says why (`NO_RECORDS`, `BASELINE_NOT_READY`, ...), **no `prediction`, nothing is stored** |
| `400 VALIDATION_FAILED` | bad `asOf` (future, too old, not a date) or an unknown `basis` |
| `403 CONSENT_REQUIRED` | a consent is missing (the message names which) |
| `429 ANALYSIS_RATE_LIMITED` | more than 6 analyses in a minute for this person (setting `STRESSGUARD_ANALYSIS_REQUESTS_PER_MINUTE`) |
| `503 ANALYSIS_NOT_CONFIGURED` | the server has no engine address or key |
| `503 ANALYSIS_UNAVAILABLE` | the engine cannot be reached, is too slow, or reported a server error |
| `502 ANALYSIS_BAD_RESPONSE` | the engine refused the call or its answer failed a check (unknown or unregistered model, number out of range, wrong data family, ...). Nothing is stored |

The error text never contains anything the engine said. The answer for the same data is the same every time (the formula is fixed); **`confidence` is data sufficiency, not the probability of being right**, and `stressIndex` is a wellness indicator relative to *your own* usual resting state. It is not a medical measurement, not a diagnosis, and must not be used for decisions about employment.

### `GET /predictions` and `DELETE /predictions`

- `GET /predictions?from=&to=&page=&size=` - your stored results, newest first (`from` inclusive, `to` exclusive, on the start of the analysed window). Each item: `id`, `windowStart`, `windowEnd`, `stressIndex`, `level`, `confidence`, `dataBasis`, `inputRecordCount`, `model` (name, version, `clinicallyValidated`), `explanation`, `createdAt`.
- `DELETE /predictions` - deletes **all** your stored results and answers `{ "deleted": n }` (audited by count only). Withdrawing `STRESS_ANALYSIS` consent does not delete them; this does.

## Daily sleep and mood check-in (typed in by the person)

One short note per person per day: how long they slept, how well, and their mood. **These are values the person typed in** (`source` is always `USER_ENTERED`). They are not measured by anything, they are not a diagnosis and **the stress analysis does not use them**. The three calls work on the **signed-in person only**: there is no person or organisation field in any request, and a smuggled `userId`, `orgId`, `source` or `version` in a body is ignored. Every role except the platform operator (`SUPER_ADMIN`) may use them, for their own notes only (an administrator or manager sees nobody else's).

### `PUT /checkins/{day}`

`{day}` is `YYYY-MM-DD`: up to one day ahead of UTC (so that a person ahead of UTC can note their own today) and not more than 366 days back. Body, all three optional but **at least one is required**:

| Field | Meaning |
|---|---|
| `sleepHours` | number from 0 to 24 with at most two decimals: the night that **ended** on that day |
| `sleepQuality` | whole number 1 (very poor) to 5 (very good) |
| `mood` | whole number 1 (very low) to 5 (very good) |

A fraction or text where a whole number is needed (`2.5`, `"3"`, `true`) is refused with `400 HTTP_400`; it is never rounded. An out-of-range value or an empty body is refused with `400 VALIDATION_FAILED` and nothing is stored. Saving a day that already has a note **replaces the whole day**: a value that is left out is removed. Answers `201` with the stored day for a new note, `200` for a replaced one. **Needs the `WELLNESS_CHECKIN` consent** (`403 CONSENT_REQUIRED` without it). The audit log gets the action `CHECKIN_SAVED` with only whether the day was new; never a value or the day.

### `GET /checkins?from=&to=&page=&size=`

Your notes, newest day first (`from` and `to` are days, both inclusive; `from` after `to` is `400`). Paged like every list (default 20, at most 100). Each item: `day`, `sleepHours`, `sleepQuality`, `mood` (a value that was not noted is left out), `source`, `createdAt`, `updatedAt`. **Needs no consent**: what was saved can always be read.

### `DELETE /checkins/{day}`

Deletes one day: `204`, or `404 NOT_FOUND` if that day has no note. **Needs no consent**: a person can always delete their own notes. Audited as `CHECKIN_DELETED` without the day or any value. Erasing the account (`POST /me/erasure`) deletes all notes and says how many (`removed.checkins`); `GET /me/export` lists them under `checkins`.

## Your own account and data (data rights)

Both calls work on the **signed-in person only**. There is no id in the request, so nobody can name somebody else. They are open to every role except the platform operator (`SUPER_ADMIN`, who has no personal readings).

### `GET /me/export`

Downloads one JSON file (`Content-Disposition: attachment; filename="stressguard-my-data-YYYY-MM-DD.json"`, `Cache-Control: no-store`) with: `account` (without the password hash), `organisation` (id, name, type, status), `consents`, `devices`, `biometricRecords`, `dailySummaries`, `checkins`, `analysisResults`, `baselines`, `recommendations`, `notifications`, `reports` and `accountEvents` (the security-log entries about the person's own actions). The `source` of every reading says `MEASURED`, `USER_ENTERED` or `SIMULATED`. It never holds the password hash, the hashes of sign-in sessions, or anybody else's data. The file is streamed in chunks of 1,000 rows. The call is audited as `DATA_EXPORTED` with row counts only. Limit: 6 calls per person per 10 minutes (then `429 RATE_LIMITED` with `Retry-After`).

### `POST /me/erasure`

Body: `{ "password": "<the current password>", "confirmation": "DELETE" }`. A wrong password answers `400 WRONG_PASSWORD` and counts towards the sign-in lock (5 wrong answers lock the account for 15 minutes). A correct one erases, in one transaction: readings, daily summaries, analysis results, baselines, recommendations, notifications, reports, devices, consent entries, sign-in sessions and the person. If nobody is left in the organisation, its name is replaced by `Erased account` and it is suspended (the row stays because the security log refers to it). The answer is `{ "erased": true, "removed": { counts... }, "stillKept": [ plain-words list ] }`; the access token stops working at once. The call is audited as `ACCOUNT_ERASED` (counts only).

Refused with `409`: `LAST_ADMIN` (the only administrator of a company that still has other people: hand over first) and `PLATFORM_OPERATOR`. Limit: 6 calls per person per 10 minutes.

**What an erasure does not remove:** the append-only security log (old person id, times, IP addresses, browser texts, a few typed texts such as a device name; no e-mail, name, reading or result) and any copy in the hosting provider's own backups. The answer says so.

## Lists

`GET` list endpoints take `page` (from 0) and `size` (default 20, **capped at 100**; invalid values are clamped, not rejected). Users also accept `q` (name or e-mail contains; `%` and `_` are plain characters), `role` and `branchId`. Audit logs accept `action`, `from`, `to` (ISO date-time), newest first. Devices, biometric summaries and daily summaries have their own filters (above). A page past the end is empty, not an error; `size=abc` is a 400.

```json
{ "items": [ ... ], "page": 0, "size": 20, "totalItems": 3, "totalPages": 1 }
```

## Errors

Every error uses RFC 9457 "problem details" with a stable machine-readable `code` and the request id (also in the `X-Request-Id` header):

```json
{
  "status": 409, "title": "Conflict", "detail": "This e-mail address is already registered",
  "code": "EMAIL_TAKEN", "requestId": "bf51f630-...", "timestamp": "2026-12-25T13:16:11Z"
}
```

| Status | Meaning | Codes you will meet |
|---|---|---|
| 400 | invalid input or a business rule | `VALIDATION_FAILED` (with an `errors` list; for summaries each entry names `records[i].field`), `WEAK_PASSWORD`, `WRONG_PASSWORD`, `ORGANIZATION_NAME_REQUIRED`, `CANNOT_TARGET_SELF`, `BRANCH_REQUIRED`, `BRANCH_DEPARTMENT_MISMATCH`, `INVALID_REFERENCE`, `ORG_TYPE_NOT_SUPPORTED` |
| 401 | not signed in, bad/expired token, or bad credentials | `UNAUTHORIZED` (the text never says why a token failed) |
| 403 | signed in but not allowed | `FORBIDDEN`; `CONSENT_REQUIRED` (summaries without effective consent) |
| 404 | not found - **also** for things that belong to another organisation (identical answer) | `NOT_FOUND` |
| 409 | conflict | `EMAIL_TAKEN`, `NAME_TAKEN` (also device names), `IN_USE`, `LAST_ADMIN`, `NOT_SUSPENDED`, `DEVICE_REVOKED`, `POLICY_VERSION_MISMATCH`, `CONCURRENT_UPDATE`, `CONFLICT` |
| 429 | rate limit or account temporarily locked (change-password) | `RATE_LIMITED`; sign-in during a lock answers 401 on purpose |
| 500 | unexpected | `INTERNAL_ERROR` - generic text; the detail only goes to the server log |

## Passwords

At least 12 and at most 128 characters; not your e-mail address (or a long part of it); not a password that uses fewer than 5 different characters. No composition rules (NIST SP 800-63B).

## Invitations

`POST /users` creates the person with status INVITED and an activation token (valid 7 days, single use). **There is no e-mail module yet.** The response contains the token only when the server runs with `STRESSGUARD_EXPOSE_ACTIVATION_TOKEN=true` (development). Otherwise `activationDelivery` is `PENDING_MAIL_MODULE` and nobody can activate the account until sending is built. This is deliberate: a token that is neither mailed nor shown must not be invented.

## Example (PowerShell)

```powershell
$base = "http://localhost:8080/api/v1"
$body = @{ accountType = "ORGANIZATION"; displayName = "Test Admin"; email = "admin@example.test";
           password = "a-long-passphrase-123"; organizationName = "Test Company" } | ConvertTo-Json
$auth = Invoke-RestMethod -Method Post -Uri "$base/auth/register" -ContentType "application/json" -Body $body
Invoke-RestMethod -Uri "$base/auth/me" -Headers @{ Authorization = "Bearer $($auth.accessToken)" }
```

## AI engine API (Phase 4, a separate service)

The AI engine is **not** part of the 45-endpoint backend API above and has its own address. The backend calls its `POST /v1/analyze` for the analysis above; people never call it. It has three endpoints; details and the method are in `ai-engine/README.md`. It is interactive at `/docs` and described at `/openapi.json`.

| Endpoint | Auth | Purpose |
|---|---|---|
| `GET /health` | none | status, model name and version, whether analysis is configured |
| `GET /v1/model` | none | the model card |
| `POST /v1/analyze` | header `X-Api-Key` (one shared key from the environment; without a configured key: `503`) | one analysis of one person's records |

**Request:** `records` (1 to 20,000; same field names and ranges as `POST /biometrics` above; `recordedAt` needs a time zone; a row as the backend returns it, with `id`, `deviceId`, `receivedAt`, is accepted and those fields are ignored), optional `windowMinutes` (5 to 120, default 15) and `asOf`.

**Answer** (`200`): `status` (`OK` or `INSUFFICIENT_DATA`), `reasons`, `model`, `prediction` (`stressIndex` 0 to 100, `level`, `confidence`, `dataBasis`, `inputRecordCount`, `windowStart`, `windowEnd`, `explanation`), `baselines`, `anomalies`, `trend` (with `forecast`), `recommendations` (always `origin: RULE_BASED`), `dataQuality`, `disclaimer`. `prediction` is `null` when the data is not enough, and `reasons` says why.

**Errors** (same shape as the backend: `detail`, `status`, `title`, `code`, `requestId`, `timestamp`): `400 VALIDATION_FAILED` (names the field, never repeats the value), `401 UNAUTHORIZED`, `413 PAYLOAD_TOO_LARGE` (about 4 MB), `422 MIXED_SOURCES` (SIMULATED sent together with MEASURED or USER_ENTERED), `503 AUTH_NOT_CONFIGURED`, `500 INTERNAL_ERROR`.

`stressIndex` is a wellness indicator relative to the person's own resting baseline. It is not a medical measurement, and `confidence` is data sufficiency, not the probability of being right.
