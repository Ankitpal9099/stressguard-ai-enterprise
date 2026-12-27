# Implementation roadmap

Date: 2026-12-27. No code has been changed for this roadmap. Work starts only after you approve a phase.

## 0. Rules for every phase (from the master prompt, kept strictly)

Each phase follows the same loop: **say what changes and which files**, make the change, **run the tests**, fix errors, **report the real results**, **document what is not finished**. Nothing is reported as passed unless it ran. Existing endpoints and features are kept (the 45 endpoints must keep working). Breaking changes are never deployed without your approval. Every push, deploy, download, new account or spending needs your separate yes, as before.

Size words: **S** a few files, **M** a module, **L** several modules and a screen, **XL** a new subsystem plus outside dependencies.

## 1. Order and why

The most urgent gap is not a new screen. **Real readings can already be stored on the public test copy, and they cannot be deleted** (`SECURITY_AUDIT.md` SA-01). So the order is: first the safety net and data rights, then identity, then real-device proof, then the learned model, then the nice dashboard and admin screens, then operations and the production-readiness report.

```
Phase 0  Save what exists                      (needs your yes to commit and push)
Phase 1  Data rights and safety net            M-L   no outside accounts
Phase 2  Identity: e-mail OTP, reset, MFA      L     needs an e-mail service
Phase 3  Real devices and honest labels        M     needs your phone and band
Phase 4  Data and machine learning             XL    needs datasets (downloads)
Phase 5  Dashboard v2 and reports              L
Phase 6  Admin panel                           L
Phase 7  Operations, security tests, privacy docs   XL   needs outside parties
Phase 8  Production-readiness report           S     only what the evidence supports
```

Phases 5 and 6 can move earlier if you want to show screens sooner; they do not depend on phase 4 (the dashboard can show the current formula, labelled as such).

## Phase 0. Save what exists  (S)

**Change:** commit and push the Bluetooth-band step and these five audit documents to GitHub.
**Files:** the 20 changed files already on this PC, plus `documentation/audit/*`.
**Tests:** the three suites (already green today).
**Needs:** your yes to commit and push. (Waiting since the last report.)
**Done when:** GitHub `main` equals this PC and the tests still pass.

## Phase 1. Data rights and safety net  (M-L)

**Goal:** a person can **delete** their account and **export** their data, and the basics that protect the public test copy are in place.

| Change | Files affected (expected) | Evidence required |
|---|---|---|
| Account deletion: a new migration `V8` giving the minimum extra rights, a service that deletes the person's readings, daily summaries, results, devices, consent rows and tokens in **one transaction**, keeps an **anonymous** audit row (no e-mail, no values), and ends all sessions. Decide with you what happens to the consent log (law may need a record; recommendation: keep only a hashed, dated proof of withdrawal). | `db/migration/V8__*.sql`, new `accountdata` module (controller, service), `AuditService` events, `ArchitectureTest` rules | New tests: after deletion nothing of the person is left (checked by querying the database), other people are untouched, a second call is safe, an admin cannot delete someone else's data through this path |
| Personal data export: `GET /api/v1/me/export` returning JSON (and CSV for readings), only the caller's own data, with the labels | `accountdata` module | Test: contains all of the caller's rows and none of another person's |
| Delete the 3 made-up demo people on the live database through the new feature | live data, once | A check that they are gone |
| Switch for the public API description (off in production) | `application.yml`, `SecurityConfig` | Test: 404 or 401 when off |
| Trusted client address behind a proxy | `ClientInfo`, `RateLimitFilter`, setting | Test with forwarded headers |
| Rate limits for the wellness endpoints (per person) | `RateLimitFilter` or a new filter | Test: 429 after the limit |
| **CI pipeline** (GitHub Actions): run backend, engine and web tests; a secret scan; a dependency audit | `.github/workflows/*.yml` | A green run on GitHub shown to you |
| Remove the seven empty folders | repository layout | Git status clean |
| Web: "Delete my account" and "Download my data" screens, with a clear warning | `web/js/views.js`, `app.js`, `api.js`, tests | Web tests + browser run |

**Needs:** a decision on the consent-log question; your yes to push (the workflow files run on GitHub's computers, free for a public repository); your yes to the one-time deletion on the live database.
**Honest limits after this phase:** deletion proves the **database rows** are gone. Backups and provider logs are separate (Phase 7). The notice text is still missing (Phase 7).
**Done when:** all tests green in CI; a deletion and an export run end to end on a local stack; documents updated.

### Phase 1 status (2026-12-27): built, tested, pushed (`4456349`) and deployed to the live backend and web page; **run once on the live copy with a made-up person: 26 of 26 checks**

| Item | Status |
|---|---|
| Account erasure (V8 `erase_person`, endpoint, service) | Done. Differences from the plan: it is in a module named `account` (not `accountdata`); the consent rows are **deleted with the person** (no hashed proof of withdrawal is kept; whether the law needs one is a question for a lawyer); no admin-side erasure |
| Export | Done as JSON only (`GET /api/v1/me/export`); **no CSV** |
| Delete the 3 demo people on the live database | **Not done.** The code is deployed; needs the owner's yes and the e-mail addresses and passwords of those people |
| Switch for the API description | Done (`STRESSGUARD_API_DOCS_ENABLED`); **live setting not changed: the live description is still public** |
| Trusted client address behind a proxy | Done (`STRESSGUARD_TRUSTED_PROXY_HOPS`, default 0); correct value for the live host **not verified** |
| Per-person rate limits | Done (in memory, per instance) |
| CI pipeline | Ran twice. First run: web job failed on its test command. After the fix (`664b519`): **all four jobs green** (backend 284 tests, web 183 on Node 24, engine with clean package audit, secret scan). Java and web packages not scanned; 3 Dependabot pull requests wait (not merged) |
| Seven empty folders | Removed |
| Web screens "Download my data" / "Delete my account" | Done; browser run 32 of 32 checks on a local stack |
| Tests | Backend 284 (was 256), web 183 (was 168), engine 70 (unchanged); all run and passing on 2026-12-27 |

## Phase 2. Identity  (L)

**Goal:** e-mail ownership is proven, a forgotten password can be recovered, MFA is available.

| Change | Notes |
|---|---|
| E-mail OTP verification at sign-up (6 digits, stored hashed, 10 minutes, 5 tries, resend limit) | Reuses `one_time_tokens` with a new purpose `EMAIL_VERIFY` (migration) |
| Forgot and reset password (single-use link or code, ends all sessions) | Uses `PASSWORD_RESET` (already allowed in the database) |
| Optional TOTP MFA (authenticator app) with recovery codes | New table, new endpoints, screens |
| "My profile" and "My sessions" (change name, sign out other devices) | Fixes SA-09 and the missing profile |
| Neutral sign-up answer (no "e-mail exists" leak), lock per client and account | SA-10 |
| Remove the development activation-token switch | |

**Needs:** **an e-mail sending service** (account, sender address, maybe a domain). I would write the code against a small interface with a **test sender** that records mail in memory, so every test runs without a provider. You choose and create the real provider account. Free tiers exist but have limits and sender-reputation rules.
**Honest limits:** without a real provider nothing is delivered; with a free provider, delivery is not guaranteed.

## Phase 3. Real devices and honest labels  (M)

**Goal:** the Bluetooth step is proven on real hardware and every number carries the right label.

| Change | Notes |
|---|---|
| **Hardware test protocol** (`documentation/HARDWARE_TESTING.md`): steps, what to record, a device matrix (phone model, Android and Chrome version, band make and model) | **You run it** on your Pixel 7a and band; I read what the screen shows and record the results; I do not log in to your account |
| Fix what the real band reveals (flag combinations, several gaps per message, RR availability, sleep behaviour) | Unknown until tested |
| Labels: show `ESTIMATED` for every derived number (index, baseline, trend, forecast) and `MISSING` for no data, in the API answers and on the screen | Mapping in `PROJECT_AUDIT.md` section 10; no data migration |
| Exact text "INSUFFICIENT DATA – MORE MEASUREMENTS REQUIRED" | Screen and API |
| Decision: stay a web page (Chrome and Edge only, page must stay open) **or** build a native Android app (background reading, real scanning) | I recommend finishing the web path first, then deciding with real results |

**Needs:** your phone and band for a test session; any other bands you own widen the matrix.
**Honest limits:** iPhone cannot be supported by a web page. A band tested once is one data point, not "supported devices".

## Phase 4. Data and machine learning  (XL)

**Goal:** replace the fixed formula with a **properly evaluated** model, or keep the formula and say so.

| Step | Detail |
|---|---|
| 1. Choose data | Public, licensed, **labelled** physiological stress datasets (for example WESAD-type lab recordings) and any consented data of your own. **I must check each licence and size, and ask you before any download.** |
| 2. Pipeline | Cleaning, window cutting, quality filters, features (mean HR, RMSSD, SDNN, pNN50, frequency features, trends), personal-baseline normalisation |
| 3. Models | A simple baseline (logistic regression), then a tree model. Compare with the current formula on the same data |
| 4. Evaluation | **Leave-one-person-out cross-validation**, precision, recall, F1, ROC-AUC, calibration curve, confusion matrix, results by group where data allows, a held-out set of different people |
| 5. Registry | Each model version recorded with data description, metrics, code hash, date; the backend checks it is `ACTIVE` (already built) |
| 6. Monitoring | A scheduled job comparing input and output distributions with the training period; alert on drift |
| 7. Report | `ai-engine/docs/MODEL_CARD.md` updated with the real, dated numbers **and their limits** |

**Needs:** your approval for each dataset download and for any new library (scikit-learn or similar); disk space; time to train on this PC.
**Honest limits (these go on the model card):**

- Lab datasets use chest or wrist sensors and induced stress. A consumer band in daily life is a different situation, so good scores there are **not** proof for this product.
- A band without beat gaps gives no HRV at all, and the model must then say so.
- No medical or clinical claim; it stays a wellness indicator.
- If the learned model is not clearly better than the formula, the formula stays and the report says so.

## Phase 5. Dashboard v2 and reports  (L)

**Goal:** a premium, accessible, responsive dashboard.

| Change | Notes |
|---|---|
| Live heart-rate and signal-quality chart; HRV chart; stress indicator; personal baseline band; daily, weekly, monthly trends; history list; device status; data-collection status | New endpoints for weekly and monthly aggregates (own data only); charts as hand-drawn SVG to keep **no third-party library** and the strict content policy |
| Downloadable report (CSV, and a printable page) of the person's own data | Fills the `reports` table writer for **own** reports only |
| Accessibility: keyboard, focus, contrast (tested already), screen-reader labels, reduced motion | Tools such as an accessibility scanner need your approval to download |
| Hide the demo generator in a production build | Setting |
| A stored browser end-to-end suite | Needs a browser test tool, approval first |

**Honest limit:** "premium" is a design judgement, not a pass or fail. I will show screenshots at 390 px and desktop widths.

## Phase 6. Admin panel  (L)

**Goal:** operators can run the service **without being able to read anyone's readings**.

| Screen or endpoint | Rule |
|---|---|
| Counts: registered users, active users (signed in within 30 days), devices by type | **Numbers only**, never a person's data |
| System, API, database and engine health; model version in use | Reads the existing health endpoints |
| Error monitoring | Needs an error tracker (see Phase 7) |
| Account management: suspend, reactivate, delete on request | Existing endpoints, plus an audit row |
| Consent overview | **Aggregate counts only** (how many people consent), never a person's choices |
| Security audit log viewer | Existing endpoints |
| **Break-glass access to readings** | **Not built.** Recommendation: a written procedure (who, why, how long, recorded) done at the database by two people, not a feature |

Permissions: a new `ADMIN_METRICS_READ` for the platform role only, tests proving no admin endpoint returns a reading.

## Phase 7. Operations, outside tests and privacy documents  (XL)

| Item | Notes | Needs |
|---|---|---|
| Environments: development, staging, production, each with its own database and secrets | Today there is one "test" copy per part | Free or paid hosting decision |
| Backup and restore, **with a real restore drill** and written result; encrypted backup | Neon's own facilities must be checked, not assumed | Provider facts or a different database host |
| Monitoring and alerts (uptime, errors, slow calls), error tracking | | A monitoring account (free tiers exist) |
| Encryption of readings by us (field-level) or verified provider encryption | SA-04 | Key storage decision |
| Load test with a real tool; first measured limits | Only then can any capacity be stated | Approval to download the tool |
| Rollback strategy and disaster-recovery plan, written and rehearsed | | |
| Outside penetration test | Someone else must do it | **You hire a tester** |
| DPDP documents: privacy notice, consent text, retention schedule, breach-response plan, processor agreements, a child-data decision, a grievance contact | **A lawyer must review**; I prepare the drafts and the checklist | Lawyer |
| Retention rules for results and logs (SA-14) | Decide with the lawyer | |

## Phase 8. Production-readiness report  (S)

A document that lists, for each requirement of the master prompt, **the evidence and its date**: test runs, load-test numbers, restore drill, penetration-test findings and fixes, hardware matrix, model metrics, legal review. Where evidence is missing the line says **"not ready"**. I will not write "production ready" unless every high-severity item is closed with evidence.

## 2. What you need to decide

1. **Phase 0:** may I commit and push the band step and these documents?
2. **Which phase first?** My recommendation is Phase 1 (data rights and safety net).
3. **E-mail provider** for Phase 2 (I can prepare the code and tests without one).
4. **Will real people use it soon?** If yes, Phases 1, 2 and 7 (privacy notice, backups) must come before they do. If it stays a personal test, the order can follow your interest.
5. **A hardware session** for Phase 3: when your phone and band are free.

## 3. What this roadmap does not promise

- No medical accuracy, no diagnosis, no use for decisions about work.
- No scalability or speed claim before a load test.
- No "industry standard" label: it is a checklist that is closed item by item with evidence.
- No date. The work depends on your approvals, outside accounts, hardware and data.
