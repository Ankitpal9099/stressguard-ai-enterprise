# Security audit

Date: 2026-12-27. Scope: backend, database, AI engine, web screen and the live test copies, as they are on this PC (GitHub `4e68aab` plus the uncommitted Bluetooth-band step).

> This is **our own** review. It is **not** a penetration test and **not** a legal opinion. Nobody outside the project has tested this system.

## 1. Method

1. Read the security-critical code: `SecurityConfig`, `AuthService`, `PasswordService`, `JwtService`, rate limiter, sign-in filters, `application.yml`, all migrations (policies, grants, constraints).
2. Re-ran **all 494 automatic tests** today (backend 256, engine 70, web 168): all pass.
3. Called the live copies today (section 3).
4. Scanned all tracked files and the whole git history for secrets.
5. Compared the result with the master prompt's security list and with `documentation/SECURITY.md` (53 known limits written earlier). This audit **keeps** those items and does not repeat all of them; it adds what the fresh check found and gives each a severity and a fix.

Severity words are about **using this with real people**, not about the test copy today:
**High** = must be fixed before real people use it. **Medium** = fix before a wider launch. **Low** = fix when convenient.

## 2. What is good (checked, not assumed)

| Area | Evidence |
|---|---|
| Passwords | Argon2id, 19 MiB, 2 passes, random salt; `PasswordServiceTest`; the sign-in spends equal time for unknown e-mails |
| Tokens | HS256 only, 15 min, issuer checked; 12 attack cases (none, garbage, expired, changed, swapped payload, wrong secret, `alg: none`, other algorithms, wrong issuer, unknown person, wrong organisation) all refused; `TokenAttackTest` |
| Refresh tokens | Only the SHA-256 is stored; single use; reuse ends the whole session and is audited |
| Authorisation | `@PreAuthorize` on every endpoint; 39 endpoints x 6 roles tested |
| Isolation of people | Service filter **and** PostgreSQL row-level security (30 policies) **and** composite foreign keys **and** column privileges. Tests connect straight to PostgreSQL as the app role |
| Admins and readings | No role has a permission to read another person's readings, **including the organisation's own admin and the platform operator** |
| Audit log | Append-only for every database role (a trigger), holds ids and counts, never a health value or a result |
| SQL injection | Parameter binding only; a build test forbids controllers from touching repositories |
| Web page | No `innerHTML` and no `eval` anywhere; strict content-security-policy; only the backend address allowed; no inline script |
| Secrets | None in the repository or its history (scan today); the app refuses to start without a 32-character secret and does so **before** migrations run |
| Consent gate | Nothing leaves for analysis without two consents; withdrawal acts at once |
| Honest labels | A simulator can never produce `MEASURED`; enforced in the database |

## 3. Fresh checks of the live copies, 2026-12-27

| Check | Result |
|---|---|
| Call a private endpoint with no token | **401**: good |
| Security headers on the API | HSTS (63072000 s, includeSubDomains, preload), `nosniff`, `X-Frame-Options: DENY`, `Referrer-Policy: no-referrer`, `Cache-Control: no-store`: good |
| Swagger UI and API description without login | **302, reachable**: see SA-06 |
| Web: one content-security-policy header, `bluetooth=(self)`, private folders answer 404 | good (checked at deploy) |
| Not done on purpose | A flood test of the sign-in limit on the live copy: it would lock sign-in for everybody for a minute |

## 4. Findings

| ID | Severity | Finding | Evidence | Fix | Roadmap |
|---|---|---|---|---|---|
| SA-01 | **High** | **No way to delete or export a person's data.** Real readings can already be stored on the public test copy and cannot be removed. The DPDP Act gives people a right to erasure and access. | No endpoint; the app role has no DELETE on users, devices, consents (`SECURITY.md` 18, 51) | Audited erasure and export, with tests; delete the 3 demo people | Phase 1 - **DONE and deployed 2026-12-27** (V8 `erase_person`, `GET /me/export`, `POST /me/erasure`, screens); **run once live with a made-up person, 26 of 26 checks**; the 3 live demo people are still there |
| SA-02 | **High** | **E-mail is never verified.** Anyone can register with anyone's address. No password reset, no MFA. | `SECURITY.md` 1 to 4; `PASSWORD_RESET` unused | OTP verification, reset, optional TOTP MFA | Phase 2 |
| SA-03 | **High** | **No privacy notice, no record of what a person was shown.** Consent refers only to a number. | `SECURITY.md` 26, 46 | Notice text reviewed by a lawyer; store the shown version and time (already versioned) | Phase 7 (text), Phase 1 (record) |
| SA-04 | **High** | **Health readings sit in plain columns.** Protection at rest depends on the host's disk or managed database. I have **not verified** what the free Neon plan provides. | `SECURITY.md` 19; no encryption code | Field-level encryption for readings with a key kept outside the database, or verified provider encryption plus access rules; document which | Phase 7 |
| SA-05 | Medium | **Rate limiting is weak where the app really runs.** The counter lives in one server's memory; behind a proxy every client may share one address; the limit covers only `POST /auth/**`. A serverless host can start many instances, so the limit may never trigger, or one noisy client may block everyone. Not flood-tested. | `RateLimitFilter` uses `getRemoteAddr()`; no forwarded-header setting; `SECURITY.md` 11, 12, 33 | Trusted forwarded address; shared store (Redis or database) or edge limit; limits on the wellness endpoints | Phase 1 - **PARTLY DONE (deployed 2026-12-27)**: per-person limit on all signed-in calls, tight limit on download and erasure, forwarded address read only when `STRESSGUARD_TRUSTED_PROXY_HOPS` is set (tested). **Not done:** shared store (counters are still per instance); the right hop count for Vercel was not verified |
| SA-06 | Medium | **The API description is public** and cannot be switched off. | Live `GET /swagger-ui.html` returned 302 today; `SECURITY.md` 14 | A setting that disables it in production | Phase 1 - **DONE in code and deployed**: `STRESSGUARD_API_DOCS_ENABLED=false` (tested). **The live setting was not changed, so the live description is still public** |
| SA-07 | Medium | **No backup, restore or disaster recovery** that has ever been exercised. | `SECURITY.md` 20 | Backup job, encrypted copy, a restore drill with a written result | Phase 7 |
| SA-08 | Medium | **No CI, no dependency-vulnerability scan, no static analysis, no automatic secret scan.** The 494 tests run only when someone runs them. | No `.github/`; `SECURITY.md` 22 | CI on every change: tests, secret scan, dependency audit | Phase 1 - **RUNS, ALL FOUR JOBS GREEN ON THE SECOND RUN**: `.github/workflows/ci.yml` (3 test suites, secret scan, engine package audit) and Dependabot. First run: web job failed on its test command; second run (`664b519`): all green (backend 284 tests, web 183 on Node 24). Java and web packages have no vulnerability scan |
| SA-09 | Medium | **Shared signing secret (HS256).** Whoever holds it can create a token for anyone. No rotation procedure; no "sign out my other devices". | `SECURITY.md` 8, 10 | Written rotation steps; later asymmetric keys | Phase 2 |
| SA-10 | Medium | **Account-lock denial of service and e-mail enumeration.** Anyone who knows an address can lock the account; sign-up reveals whether an address exists (409). | `SECURITY.md` 5, 6 | Lock per client-and-account; neutral sign-up answer once e-mail exists | Phase 2 |
| SA-11 | Medium | **One shared key between the backend and the engine, and the engine has its own public address and no rate limit.** | `SECURITY.md` 36; `hmac.compare_digest` used | Per-environment keys with rotation; rate limit or private network; a data-processing agreement with the host | Phase 7 |
| SA-12 | Medium | **Tokens are readable by a script on the page** (kept in `sessionStorage`). Protected only by the strict content policy. | `SECURITY.md` 42 | Keep the policy; consider a "backend-for-frontend" with secure cookies if XSS risk rises | Phase 5 |
| SA-13 | Medium | **Real health data on a public, open-sign-up test copy.** The screen asks for a tick box and a made-up e-mail, but anybody with the link can store readings. | `SECURITY.md` 44, 51 | Until SA-01 and SA-03 are done: do not give the link to people who should not store health data | now |
| SA-14 | Medium | **Stored analysis results, consent log and audit log have no retention rule.** | `SECURITY.md` 20, 37 | Retention per table, decided with the privacy officer | Phase 7 |
| SA-15 | Low | **`MEASURED` is a claim.** A person can declare a device type and send forged numbers for it. | `SECURITY.md` 25, 39 | Say so on screen; never use it for decisions about the person | Phase 3 |
| SA-16 | Low | **Audit noise and echoed paths**; the start-up log names the database host. | `SECURITY.md` 17, 41 | Cap and sanitise; remove host from the log | Phase 1 |
| SA-17 | Low | **Same-second gap** after a password change. | `SECURITY.md` 7 | Compare with millisecond time | Phase 2 |
| SA-18 | Info | **No penetration test, fuzzing, load test, accessibility scan.** | `SECURITY.md` 21, 22 | Phase 7: tools (needs your approval to download) and an outside tester | Phase 7 |
| SA-19 | Info | **A real band was never tested** against the page's Bluetooth code: parsing quirks, flag combinations, several gaps per message, sleep behaviour are unknown. | `SECURITY.md` 52, 53 | Hardware test protocol | Phase 3 |

## 5. What this audit could not check

- Anything that needs hardware (real band, other phones).
- Anything that needs an outside party: penetration test, legal review, hosting-provider encryption and backup facts.
- Anything that needs a download I have not been approved to make: dependency-vulnerability database, a load-test tool, an accessibility scanner.
- The 138 Java files beyond the security-critical ones: I relied on the tests and the architecture test.

## 6. Privacy law: India's DPDP Act (checklist only, **not legal advice**)

I searched for the current status. What the sources say (from search-result summaries; I did not open the official pages myself, so verify the dates in the Gazette text):

- The **Digital Personal Data Protection Rules, 2025** were notified on about **14 November 2025** and are phased in over about **18 months**, so most duties start around **May 2027**. One source lists the Data Protection Board rules as in force at once and the consent-manager rules from 14 November 2026.
- Sources: [PIB document](https://static.pib.gov.in/WriteReadData/specificdocs/documents/2025/nov/doc20251117695301.pdf), [SCC Online summary](https://www.scconline.com/blog/post/2025/12/26/digital-personal-data-protection-rules-2025-key-highlights/), [YourStory report](https://yourstory.com/2025/11/digital-personal-data-protection-dpdp-rules-2025-rollout-over-18-months).

Topics a qualified lawyer must confirm for this product (each is a question, not an answer):

| Topic | Why it matters here | Status in the project |
|---|---|---|
| Notice and consent: clear, specific, withdrawable | Two consents exist and are logged | **No notice text** |
| Rights: access, correction, erasure, grievance, nominee | Readings and accounts | **No erasure, export or correction** (SA-01) |
| Reasonable security safeguards | Heart-rate data is sensitive in practice | Partly (see section 2); gaps SA-04, SA-07 |
| Breach notification to the Board and affected people | Needs a process | **No incident process or contacts** |
| Children (under 18): verifiable parental consent | The sign-up has no age check | **Missing** |
| Retention: delete when the purpose ends | Defaults 90 and 730 days | Our defaults; no legal review (SA-14) |
| Processors: the host and the engine host | Health-related data crosses to a second service | **No agreements** (`SECURITY.md` 35) |
| Cross-border transfer | Vercel and Neon regions are not checked here | **Unknown** |
| Employer and employee consent | May not count as freely given | Group views are not built, on purpose |

## 7. Rules that stay in force for every later phase

1. No health value, result or token in a log or an audit row.
2. No role reads another person's readings. Any exception needs a written, dated, purpose-bound procedure and an audit row, and the default answer is "do not build it".
3. Every new endpoint: permission, validation, rate limit, audit entry, and a test that proves each.
4. Every change to the database: a new migration, never an edit of an old one; the application role gets the minimum right.
5. A security claim is made only with a test or a check that ran, and is recorded with its date.
