# API documentation (Phase 3)

Base path: `/api/v1`. All bodies are JSON. The machine-readable description (OpenAPI 3) is served by the running application:

- `GET /v3/api-docs` - the OpenAPI document
- `GET /swagger-ui.html` - interactive page (use "Authorize" and paste the access token)

Both are public in this phase (see the limits in `SECURITY.md`).

This API has **32 endpoints**. The test `TenantIsolationTest` lists the endpoints of the running application and fails if one is missing from the isolation checks; `RbacTest` fails if one is missing from the role matrix. The one exception is `POST /auth/change-password`: its answer depends on the password in the body, so it has its own tests in `AuthFlowTest` instead.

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

Business rules on top of the permissions (all tested):

- Roles you may hand out: ORG_ADMIN gives ORG_ADMIN, HR_MANAGER, BRANCH_MANAGER, EMPLOYEE. HR_MANAGER gives EMPLOYEE only. Nobody gives SUPER_ADMIN or INDIVIDUAL. Only COMPANY organisations can invite people. HR_MANAGER can only change EMPLOYEE accounts.
- Nobody can change their own role or suspend themselves (`CANNOT_TARGET_SELF`).
- An organisation always keeps at least one active ORG_ADMIN (`LAST_ADMIN`).
- A BRANCH_MANAGER needs a branch (`BRANCH_REQUIRED`); a department must belong to the person's branch (`BRANCH_DEPARTMENT_MISMATCH`).
- A branch or department that is still referenced cannot be deleted (`IN_USE`).
- Branch and department names are unique per organisation, ignoring case (`NAME_TAKEN`).
- The Super Admin sees organisations and the platform audit log, **never** people, branches or departments.

## Lists

`GET` list endpoints take `page` (from 0) and `size` (default 20, **capped at 100**; invalid values are clamped, not rejected). Users also accept `q` (name or e-mail contains; `%` and `_` are plain characters), `role` and `branchId`. Audit logs accept `action`, `from`, `to` (ISO date-time), newest first.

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
| 400 | invalid input or a business rule | `VALIDATION_FAILED` (with an `errors` list), `WEAK_PASSWORD`, `WRONG_PASSWORD`, `ORGANIZATION_NAME_REQUIRED`, `CANNOT_TARGET_SELF`, `BRANCH_REQUIRED`, `BRANCH_DEPARTMENT_MISMATCH`, `INVALID_REFERENCE`, `ORG_TYPE_NOT_SUPPORTED` |
| 401 | not signed in, bad/expired token, or bad credentials | `UNAUTHORIZED` (the text never says why a token failed) |
| 403 | signed in but not allowed | `FORBIDDEN` |
| 404 | not found - **also** for things that belong to another organisation (identical answer) | `NOT_FOUND` |
| 409 | conflict | `EMAIL_TAKEN`, `NAME_TAKEN`, `IN_USE`, `LAST_ADMIN`, `NOT_SUSPENDED`, `CONCURRENT_UPDATE`, `CONFLICT` |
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
