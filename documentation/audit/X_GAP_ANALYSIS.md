# StressGuard X: gap analysis (audit of the 14 modules)

Date: 2026-12-27. Written before any StressGuard X code. Nothing here changes the application.

**What was audited:** the repository as it stands (remote head `c0c7553` plus the Phase 1 work that is finished and tested on this PC but not yet committed: erase and export, limits, CI file), the existing audit documents, the code that matters for each module, and this PC. Backend 284 tests, web 183, AI engine 70, all passing on 2026-12-27.

**Labels used below**

| Label | Meaning |
|---|---|
| EXISTS | built and tested; the test or document that proves it is named |
| PARTLY | some of it exists; the missing part is named |
| MISSING | nothing exists |
| PLATFORM LIMIT | cannot be done the way the prompt words it; the reason and the nearest honest alternative are given (details and sources in `X_PLATFORM_FACTS.md`) |

## 0. Short answer

StressGuard today is a **web page** (installable on Android Chrome) with a **Java backend** and a **Python engine that uses a fixed formula**. It can read **one kind of Bluetooth device** (a standard heart-rate band) through the browser, store one-minute summaries, and compute a wellness index against the person's own baseline. It has privacy and security foundations that are better than most prototypes.

StressGuard X, as written, needs things the web page cannot do: a **native Android app** (Health Connect, background work, a real device scan list), a **native iOS app** (HealthKit, CoreBluetooth), a **camera pipeline**, a **data model that records the method, confidence and status of every single measurement**, a **stored personal baseline**, and **trained or at least validated prediction models**. None of these exist. Some parts of the prompt cannot be met as written (see section 15). Nothing that exists has to be thrown away: the backend, the database rules, the consent and audit design and the engine contract are all reusable.

## 1. Module 1: mobile installation

| Requirement | Status | Evidence / gap |
|---|---|---|
| Installable on Android | PARTLY | The web page is a PWA (manifest, service worker, icons). It was checked as "installable" in headless Edge, **never on a real phone** (documented). No native Android project exists. |
| iOS app | MISSING / PLATFORM LIMIT | Nothing exists. A real iOS app needs a Mac with Xcode (or a cloud Mac) and an Apple account. This PC runs Windows. |
| Native Bluetooth, camera, background sync | MISSING | The page uses Web Bluetooth only (Chrome and Edge). The service worker only stores the page files for offline start; it does **no** background work. |
| Push notifications with consent | MISSING | `notifications` table exists but nothing writes to it and nothing sends push. |
| Secure login, user-specific data | EXISTS | Argon2id password hashing, short tokens, refresh rotation, per-person row-level security (`SECURITY.md`, `PersonalDataSecurityTest`, `TenantIsolationTest`). Tokens live in `sessionStorage`, which is wrong for a native app (it will need the platform secure store). |
| Detect options and explain permissions | PARTLY | The band step explains what it reads and what it does not, and hides the button where Web Bluetooth is missing. No general "what can this phone do" screen. |

## 2. Module 2: Bluetooth connectivity

| Requirement | Status | Evidence / gap |
|---|---|---|
| Scan and list nearby devices | PLATFORM LIMIT (web) / MISSING (native) | Web Bluetooth shows the **browser's own chooser**; the page never sees a scan list. A scan list needs a native app. |
| Connect, disconnect, status | EXISTS (web, fake band only) | `web/js/ble.js`, `band.test.mjs`; one browser run of 27 checks with a **fake** band. **No real band has been tried with the Enterprise page.** (The old demo app was tried with a real band.) |
| Save trusted device, auto-reconnect | PARTLY | The page reconnects a dropped band at 2, 4, 8, 15 s (12 tries) within one session. It does not remember the device after a restart. |
| Streaming, connection quality | PARTLY | Heart rate and beat gaps stream once a second. No signal-strength or quality display. |
| Battery, last sync | MISSING | The Battery service is not read. "Last sync" is not shown for the band. |
| Heart rate, beat gaps, HRV | EXISTS (web) | `band.js`: one-minute windows, RMSSD only when the beats are clean enough, thin minutes skipped. |
| Respiration, skin temperature, SpO2, steps | PLATFORM LIMIT | The standard heart-rate service does not carry them. Other standard services exist (for example the pulse-oximeter and health-thermometer services) but few wearables expose them. Anything else needs a maker's own SDK. No such device is available here. |
| Device-specific error handling | PARTLY | Generic messages (cancelled chooser, lost link, no skin contact). Nothing per make or model. |

## 3. Module 3: smartwatch and fitness band integration

| Requirement | Status | Evidence / gap |
|---|---|---|
| Device management and **compatibility registry** | MISSING | `devices.device_type` has the labels `SMARTWATCH` and `SMARTPHONE` but they are only labels; nothing reads a watch. There is no registry of "which device gives which metric". |
| Health Connect (Android) | MISSING | The phone used here (Pixel 7a, Android 17) has Health Connect built in. No code reads it. It needs a **native** app. |
| HealthKit (iOS) | MISSING / PLATFORM LIMIT | Needs a native iOS app (see module 1). |
| Maker APIs (Samsung, Garmin, Fitbit, Apple Watch, Pixel Watch) | MISSING | Each has its own access rules; several need a business approval or are in transition. See `X_PLATFORM_FACTS.md`. None can be promised. |
| Current and resting heart rate, HRV history, steps, sleep, recovery | PARTLY | Heart rate and HRV exist for a band. Resting heart rate is **not stored**: the engine works it out per request from the last 28 days. Steps are stored as a column but no source fills them. No sleep, no recovery. |
| Battery and sync status | MISSING | |

## 4. Module 4: camera wellness scanner

**Everything is MISSING.** There is no camera code, no face tracking, no signal-quality logic, no consent purpose for the camera, no table for camera sessions or derived camera values, and no reference data.

What does carry over: the honesty rules (never invent a value; say "unable to obtain" instead), the `UNAVAILABLE` label, and the rule that nothing leaves the device except what the person approves. Raw video would never be stored (the prompt's default and ours).

What the literature supports (`X_PLATFORM_FACTS.md`, section 8): camera-based **pulse** has reasonable evidence in controlled conditions and degrades with movement and poor light. I found **no** solid evidence for HRV from a phone camera and none on skin-tone effects. So the plan limits the first camera module to an **experimental pulse estimate** and says so on screen.

## 5. Module 5: multi-sensor fusion engine

Today: `biometric_records` holds one **summary row per window** with several optional measures (heart rate, HRV, respiration, temperature, EDA, steps), one `source` label per row (`MEASURED`, `USER_ENTERED`, `SIMULATED`, `UNAVAILABLE`), one `quality_score` per row, and the device. The database already refuses to store simulated data as measured data. The engine refuses to mix `SIMULATED` with real data.

| Requirement | Status | Gap |
|---|---|---|
| Per measurement: user, device, source, type, value+unit, time | PARTLY | Columns exist, but one row holds several measures, with one quality score for all. |
| Quality, confidence | PARTLY | `quality_score` per row; **no confidence**, and no per-measure quality. |
| Method, algorithm/model version | MISSING | Not stored for readings. (Predictions do store the model version.) |
| Status measured / estimated / derived / missing | PARTLY | The four existing labels do not include ESTIMATED or DERIVED. A camera pulse is an estimate; an RMSSD from beat gaps is derived. |
| Compare sources, find conflicts, avoid double counting | MISSING | Duplicates are prevented **per device and start time only** ("first write wins"). The same heartbeat seen by a band and by a watch that syncs into Health Connect would be counted twice. |
| Show the source of each reading | PARTLY | Each stored row has its source and device; the web page shows labels per data set, not per reading. |
| Never combine incompatible signals | EXISTS in part | `SIMULATED` is never mixed with real data (engine 422, tested). Nothing yet decides how a camera estimate and a band measurement may be compared. |

This module needs a **new data model** (a row per measurement, or a side table of "measurement facts") before the camera or Health Connect can be stored honestly. It is the first thing to build after the app shell.

## 6. Module 6: Personal Digital Twin

| Requirement | Status | Gap |
|---|---|---|
| Personal resting heart rate, HRV baseline, daily variation | PARTLY | The engine computes a personal baseline **inside each analysis** (median and robust spread of the last 28 days; needs at least 100 resting minutes on 3 days). It is **not stored**; `user_baselines` is an empty table. |
| Weekly and monthly trends, activity, sleep, sensor reliability | MISSING | The engine has a daily trend and a short forecast of the index only. |
| Reports, daily summary | MISSING | `reports` table exists, nothing writes it. |
| Anomaly detection | PARTLY | The engine flags unusual single readings against the person's own history (robust z-score and Mahalanobis distance). Fixed rules, not learned. |
| Data quality score | PARTLY | "Data sufficiency" per analysis; no long-term quality score. |
| "Not one universal baseline" | EXISTS | Every analysis uses the person's own history or refuses. |

I would call this a **personal baseline profile** in the product text. "Digital twin" suggests a validated model of the body, which this is not.

## 7. Module 7: predictive AI

| Requirement | Status | Gap |
|---|---|---|
| Forecasting, deviation prediction, recovery forecast | PARTLY | A damped-trend forecast of the daily **index** (statistical, no learning). No recovery model. |
| Gradient boosting, random forest, anomaly models, deep learning | MISSING | There is **no training data** and, more important, **no ground truth** for "stress" (no labelled outcomes). A model trained on made-up or unlabelled data would only learn the formula that produced it. |
| Horizon, supporting signals, version, uncertainty, quality, limits | PARTLY | The engine's answer already carries signals, version, a confidence that means "data sufficiency" (not accuracy), and its limits. It states no horizon beyond "next days". |
| No accuracy claims | EXISTS | The documents and the engine's model card say accuracy on people has not been measured. |

## 8. Module 8: AI wellness assistant

**MISSING.** No assistant, no chat screen, no data-to-answer layer. See the roadmap for the two designs (answers built from the person's own stored facts, with and without an outside language model) and the privacy decision that choice needs.

## 9. Module 9: mobile dashboard and the 12 screens

The web page is one scrolling page with three steps (consent, data, analyse), a result card, saved results, the band block and the new "Your account and data" card.

| Screen asked for | Status |
|---|---|
| 1 Home dashboard | PARTLY (result card, no live tiles) |
| 2 Connect Bluetooth | PARTLY (band block, web only) |
| 3 Smartwatch management | MISSING |
| 4 Camera scanner | MISSING |
| 5 Live sensor monitoring | PARTLY (band status line only) |
| 6 Personal digital twin | MISSING |
| 7 Wellness history | PARTLY (saved results table and chart) |
| 8 AI predictions | PARTLY (forecast text in the result) |
| 9 AI assistant | MISSING |
| 10 Reports | MISSING |
| 11 Privacy and permissions | PARTLY (two consents, notice, download, erase; no per-source consent) |
| 12 Device settings | MISSING |

The current page is a plain, tested test client, not a "premium" design. A new mobile UI is a real piece of work and should be designed once the data it shows exists.

## 10. Module 10: automatic monitoring and synchronisation

| Requirement | Status | Gap |
|---|---|---|
| Sync while connected, show last sync | PARTLY | Sends each finished minute; shows stored and waiting counts. |
| Network interruptions | PARTLY | Failed minutes wait in a queue (up to 4 hours). |
| Queue **securely**, recover from restarts | **MISSING** | The queue is a plain list **in memory** (`band.js`). Closing or reloading the page loses it. |
| No duplicates | PARTLY | Server side per device and start time only. |
| Background behaviour, pause | PLATFORM LIMIT | A web page cannot keep a Bluetooth link alive in the background; the page keeps the screen awake instead. The native app can use a foreground service on Android with a visible notification. iOS is stricter. A "pause" button exists as "Stop". |

## 11. Module 11: privacy and security

| Requirement | Status | Evidence / gap |
|---|---|---|
| Explicit consent per source | PARTLY | Two purposes today: `BIOMETRIC_PROCESSING`, `STRESS_ANALYSIS`. Camera, Health Connect, HealthKit, notifications each need their own purpose. |
| Camera and Bluetooth permission management | MISSING | |
| Secure authentication, roles | EXISTS | Tested. No e-mail verification, no password reset, no second factor yet (audit Phase 2). |
| Encryption in transit | EXISTS | HTTPS, HSTS (live check). |
| Encryption at rest | PARTLY | The database provider's disk encryption only. No application-level encryption of readings. Not verified for the live Neon database. |
| Export, delete | EXISTS (Phase 1) | Built, tested, pushed and deployed on 2026-12-27; run once on the live copy with a made-up person (26 of 26 checks). |
| Audit log, retention | EXISTS | Append-only log with no readings in it; raw 90 days, daily 730 days (defaults, to be set with a privacy officer). |
| Privacy policy | MISSING | No text; needs a lawyer. |
| DPDP review | MISSING | Needs a lawyer. The Rules were notified in November 2025; most duties apply from May 2027 (`X_PLATFORM_FACTS.md`, section 9). |
| Nothing sensitive in public APIs or admin screens | EXISTS | Row-level security: not even an Org Admin reads another person's readings (tested). |

## 12. Module 12: admin and device control centre

| Requirement | Status |
|---|---|
| Admin screens | MISSING (the API has user and organisation management; no admin web screen) |
| Registered users, device types, connections, camera metadata | MISSING (counts could be built **without** reading any reading) |
| API and engine health | PARTLY (`/actuator/health` and the engine `/health` exist; no screen) |
| Prediction jobs, failed measurements, errors, model versions, usage | MISSING (the model card row exists in `model_versions`) |
| No raw footage, no unrestricted sensitive access | EXISTS by design (nobody can read another person's readings; no video is stored because no video exists) |

## 13. Module 13: testing and validation on real devices

| Area | Today |
|---|---|
| Android | One Android phone (Pixel 7a, Android 17) is connected to this PC. Not used for StressGuard yet. |
| iOS | **No device, no Mac.** Cannot be tested here. |
| Smartwatch | **None known to be available.** What watch or band the owner has decides what can be tested for real. |
| Camera | Needs people in different light, movement and skin tones, and a reference heart-rate device. A chest or arm band is the only reference known to be available. This is a small comparison, **not** a validation study. |
| AI | Missing data, noise, conflicts, bad timestamps are partly covered for the engine (70 tests, a break-it check). No independent data set exists. |

The old demo app was tried on the Pixel 7a with a real band. The Enterprise web page was **not**.

## 14. Module 14 and the rest of the repository

Reusable as it is: the database design and row-level security, the consent and audit tables, the ingestion rules and honest labels, the engine contract and its refusals, the test approach (real database, break-it checks, browser runs), the CI file (written, never run), the documents.

To be replaced or extended: `sessionStorage` token storage (native secure store), the memory-only queue, `biometric_records` (needs measurement-level facts), the engine (needs stored baselines and more inputs), the one-page web UI.

Unfinished from the earlier roadmap and still true: no e-mail identity (verification, reset, second factor), no reviewed privacy notice, no backups or restore test, no load test, no monitoring, Phase 1 not committed or deployed, the live copies run the older code with Swagger public and three made-up demo people in the live database.

## 15. Where the prompt cannot be met as written

1. **"Scan nearby Bluetooth devices and display names" in a web page**: not possible. A native app can.
2. **iOS Bluetooth through the web**: Safari on iPhone does not support Web Bluetooth. Only a native iOS app can read a band.
3. **"Supports Samsung, Pixel Watch, Fitbit, Garmin, Apple Watch"**: each has different, changing access rules; some need an approved business account or are being replaced. The honest form is a registry that lists, per device, what was **actually tested** (`X_PLATFORM_FACTS.md`, sections 3 to 6).
4. **HRV from the camera**: no evidence found that it is reliable on phones. Shown as not supported.
5. **"Test on real devices" for iOS and watches**: not possible without hardware and, for iOS, a Mac.
6. **"Predictive AI with gradient boosting and deep learning"**: not honestly possible without real, labelled data from many people. What is possible is statistical trends and anomaly detection, clearly labelled.
7. **"World-class", "digital twin", "predict"**: product words. The screens must keep the limits next to the numbers.
8. **Every module in one go**: the prompt itself asks for phases with evidence after each; the roadmap follows that.
