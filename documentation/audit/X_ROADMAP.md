# StressGuard X: roadmap (honest, phased, evidence-based)

Date: 2026-12-27. Based on `X_GAP_ANALYSIS.md` and `X_PLATFORM_FACTS.md`. This is a **plan**, not a promise of dates. Sizes are S, M, L, XL (relative effort); I give no calendar estimates because the biggest unknowns (hardware, approvals, outside rules) are not mine.

## 1. Ground rules (the prompt's rules plus the ones already in force)

1. Nothing is "done" because a screen exists. A feature is done when it has **test evidence from the real thing** (real phone, real band, real database) written into `TESTING.md`.
2. No fake Bluetooth, camera or watch data presented as real. Test doubles (a fake band, a recorded or synthetic signal) are allowed **only in tests**, are labelled `SIMULATED`, and never reach a live copy as `MEASURED`.
3. No invented device compatibility. A **compatibility registry** lists, per device, what was actually seen on a real device and when.
4. No accuracy, prediction or validation claim without a measured result that is shown with its limits.
5. No diagnosis, no emotion or mental-health inference from faces, no medical claims, no emergency decisions.
6. Raw camera frames are never uploaded or stored. Derived values only, with the person's consent, and the person can delete them.
7. Every new data source has its **own consent purpose**, can be turned off, and its data is covered by the export and the erasure.
8. Every commit, push, deployment, download, account and spend needs a fresh yes from the owner.
9. Documents are updated in the same phase; open items stay listed.

## 2. How the prompt's 12 phases map to this plan

| Prompt phase | In this plan |
|---|---|
| 1 Audit | **Done**: `X_GAP_ANALYSIS.md`, `X_PLATFORM_FACTS.md`, this file |
| (not in the prompt) | **X0** Finish and ship the data-rights work (it protects real health data) |
| 2 Mobile app architecture and installation | **X1** |
| 3 Bluetooth | **X2** |
| 6 Fusion (data model part) | **X3**, moved forward because camera and Health Connect cannot be stored honestly without it |
| 4 Smartwatch and health platforms | **X4** |
| 5 Camera rPPG prototype | **X5** |
| 6 Fusion engine | **X6** |
| 7 Personal Digital Twin | **X7** |
| 8 Predictive AI | **X8** |
| 9 AI Wellness Assistant | **X9** |
| 10 Dashboard and admin | **X10** |
| 11 Privacy, security, testing | **X11** (also threaded through every phase) |
| 12 Production deployment | **X12** |

The earlier roadmap (`IMPLEMENTATION_ROADMAP.md`, phases 0 to 8) is partly absorbed: its Phase 1 is **X0**, its e-mail identity phase is a **prerequisite before real people are invited** (see section 5), its real-band phase is **X2**, ML is **X8**, dashboard and admin are **X10**, operations are **X12**, compliance is **X11**.

## 3. Phases

### X0. Finish and ship data rights (S)
- **Status 2026-12-27 (later):** pushed (`4456349`) and deployed to the live backend and web page. First CI run: 3 of 4 jobs green; the web job failed on its test command. The fix was pushed (`664b519`) and the second CI run was **all four jobs green**. **Done later the same day:** a real download and erasure on the live copy with a made-up person, 26 of 26 checks. **Still open:** deleting the 3 demo people, switching the live API description off, the 3 waiting Dependabot pull requests.
- **What:** commit and push the Phase 1 work and these audit documents; read the first real CI run; then deploy the new backend and web page to the live copies; delete the three made-up demo people on the live database with the new feature; switch the public API description off.
- **Needs from you:** a yes for the push; a **separate** yes for the deployment; a separate yes for the deletion of the three demo people and for the live setting change.
- **Evidence:** CI run result (green or red, reported as it is); a live erase-and-export check with a made-up person; live Swagger answering 404.
- **Cannot claim afterwards:** that backups are erased, that the audit log is erased, that the consent-record handling is legally approved.

### X1. Android app shell and installation (L)
- **What:** a Capacitor Android project around the existing web app (recommended route A); app icon and name; secure token storage in the Android Keystore instead of `sessionStorage`; a "what can this phone do" screen (Bluetooth, camera, Health Connect present or not, notifications) with a plain explanation before each permission; build and install on the connected Pixel 7a over `adb`.
- **Needs from you:** yes to the downloads (Node packages for Capacitor and the plugins, Gradle and Android libraries; sizes to be shown before downloading); you plug in the phone and accept the install prompt. Google Play is **not** needed to install on your own phone.
- **Evidence:** the app installs and signs in on the real phone; token survives an app restart and is not readable from the web storage; unit and device checks listed.
- **Not covered:** iOS (needs a Mac; see decisions), Play Store release, push notifications (they come with X10).
- **Cannot claim:** "available on iOS".

### X2. Native Bluetooth (L)
- **What:** scan list with names and signal strength, connect and disconnect, connection state, **battery** (Battery service), reconnect, remember the device id, a **foreground service** with a visible notification while collecting, pause button, a **persistent queue on the phone** (survives restarts; stored in app-private storage) with the existing duplicate rule, last-sync time, plain error messages per failure. Heart rate and beat gaps from the standard service; other standard services read **only if the device really exposes them**.
- **Needs from you:** the real BLE heart-rate band (or chest strap); which one it is, for the registry.
- **Evidence:** a real session with the real band on the Pixel 7a: scan, connect, 30-minute collection with the screen locked, band switched off and on, airplane mode on and off, app killed and reopened, nothing lost or doubled; results written to `TESTING.md` and the compatibility registry.
- **Cannot claim:** any band other than the one tested; background collection on iPhone.

### X3. Measurement data model v2 (L)
- **What:** migration `V10` (planned as `V9`; **`V9` was used on 2026-12-28 for the typed-in sleep and mood check-in**, which holds only `USER_ENTERED` answers and is not this model; old migrations are never edited): a per-measurement fact table or equivalent with user, device, source, type, value and unit, time, **quality, confidence, method, algorithm and version, status MEASURED / ESTIMATED / DERIVED / UNAVAILABLE** (plus the existing `SIMULATED` and `USER_ENTERED`); new consent purposes (camera analysis, health platform import, notifications) and a **device compatibility registry** table; rules enforced **in the database** like today (a camera estimate can never be stored as measured, simulated data can never be stored as real); a rule to avoid counting the same heartbeat twice across sources; export and erasure extended to every new table; existing data and endpoints keep working.
- **Evidence:** database tests on real PostgreSQL, a strict-owner test for the erase function (as in Phase 1), migration test from V9, API contract and isolation tests extended.
- **Cannot claim:** that conflicts between sources are resolved correctly; that is X6.

### X4. Health Connect (Android) (L)
- **What:** read heart rate, resting heart rate, HRV (RMSSD), steps and sleep from Health Connect with explicit consent; import into the new model as **imported** data with the source app named; skip what is not there (no invented values); the registry lists what each connected watch actually delivered.
- **Needs from you:** the watch or band you own, paired with its own app so that it writes into Health Connect; yes to downloads. If you have no watch, this phase can only be built and tested with **data written by a test app into Health Connect**, and results are labelled as tested that way.
- **Evidence:** a real sync from your real watch on the Pixel 7a; the Health Connect "app permissions" screen compared with what we imported; what was **not** available is listed.
- **Not covered:** Samsung, Garmin and Fitbit direct APIs (access rules in `X_PLATFORM_FACTS.md`); Google Play health-app declaration (needed only to publish); HealthKit.
- **Cannot claim:** support for any watch that was not used.

### X5. Camera pulse scanner: research prototype (XL)
- **What:** an **experimental** module, off by default, behind its own consent: front camera, face and region tracking only to place the measurement, forehead and cheek regions, light, movement and focus checks, a countdown, a signal-quality score, and a pulse estimate **only** when quality passes. If not: exactly "Unable to obtain a reliable measurement. Please try again." No video is stored or uploaded; only an approved derived value (pulse, quality, method, version, status ESTIMATED) is saved. No HRV, no blood pressure, no SpO2, no emotion, no stress from the face.
- **Order of work:** (1) the signal-processing code with tests on **synthetic** signals (labelled as such); (2) the quality gate; (3) the on-device camera on the Pixel 7a; (4) a comparison against the real band, at rest, several people if you can find volunteers who agree, in different light.
- **Needs from you:** yes to downloads (a face-landmark library and its model file; I must check the model licence first); people willing to be tested; written consent from each; the band as the reference.
- **Evidence:** per session: camera estimate, band reading, difference, quality score; summary as mean absolute error and agreement limits **with the number of people and conditions**; failure rate. This is a small comparison, **not** a clinical validation, and the screen says so.
- **Cannot claim:** accuracy across skin tones (unknown unless volunteers cover them), HRV, any health use.

### X6. Multi-sensor fusion (L)
- **What:** compare compatible measures from different sources at the same time; detect conflicts (for example band and watch disagree by more than a stated tolerance); detect gaps; refuse unreliable inputs; never merge a camera estimate with a measured value into one number; show source, quality, confidence and uncertainty per reading.
- **Evidence:** tests for missing data, noise, conflicts, wrong timestamps, duplicate sources; a break-it-on-purpose check of the new code (as for earlier phases); a real run with band plus watch plus camera on the phone.
- **Cannot claim:** that the fusion is "accurate"; it is consistent and transparent, which is what the tests show.

### X7. Personal baseline profile ("Digital Twin") (L)
- **What:** store each person's own baseline (resting heart rate, HRV, daily rhythm, weekly and monthly summaries, activity and sleep where the data exists, per-sensor reliability) in the existing `user_baselines` table (extended as needed); daily, weekly and monthly reports (the `reports` table); anomaly detection against the person's own history; a long-term data-quality score. Nothing is shown until there is enough data; no universal comparison.
- **Evidence:** tests on made-up people (labelled), plus your own real data over days, shown with its gaps.
- **Cannot claim:** that it models the body; it describes the person's own past readings.

### X8. Predictive analytics (L, and only as far as the data allows)
- **What:** statistical forecasting of the person's own trend with a horizon and an uncertainty band; anomaly detection; recovery trend from validated inputs only. Machine-learning models (gradient boosting, forests) are added **only if** a real data set with a defensible target exists. There is none today.
- **Needs from you:** a decision on where real, consented data could come from (volunteers, a public data set with a licence we may use); each download needs a yes.
- **Evidence:** a written evaluation protocol before any model: split **by person** (not by row), no future data in the training set, a simple baseline to beat, results with confidence ranges. A model that does not beat the baseline is not shipped.
- **Cannot claim:** predictive accuracy, or that "stress" is predicted; the engine says "wellness indicator, not validated".

### X9. AI wellness assistant (M to L)
- **What, step one (recommended):** answers built from the person's **own stored facts** by fixed rules and templates (current heart rate, HRV change, change from baseline, which sensors are connected, why a reading was unreliable, this week's pattern), with low-risk general suggestions (breathing, breaks, water, sleep routine, light activity). No outside service, no data leaves our servers.
- **What, step two (only if you choose it):** a language model that **rephrases** answers from a fixed fact list. It would need a separate consent, a vendor review, and a check that every number in a reply appears in the facts. Health data would go to that vendor, which is a privacy decision for you and a lawyer.
- **Rules in both:** no diagnosis, no medicines, no emergency decisions; for talk of self-harm or an emergency it shows a fixed message to contact local emergency services or a trusted person.
- **Evidence:** a question set with expected answers, tests for "no data" and "unreliable data" answers, a check that no answer states a number not in the facts.

### X10. Dashboard v2 and admin centre (XL)
- **What:** the 12 screens in a mobile-first design, built after the data exists; push notifications with consent; an admin centre showing **counts and health only** (users, device types, connection and sync status, failed uploads, API and engine health, prediction jobs, model versions, usage), never readings or camera data, with every admin view written to the audit log.
- **Evidence:** screenshots at phone width, accessibility checks, browser and device runs; tests that an admin cannot read any person's readings.

### X11. Privacy, security and test pass (L)
- **What:** privacy notice and consent text **written with a lawyer**; DPDP review; retention periods decided with a privacy officer; an outside look at security (a penetration test is not in this repository's means; it needs a person or firm); load test before any scale statement; backup and restore test; e-mail identity (verification, reset, second factor) before real people are invited; full device test matrix: Android (permissions, scanning, connection, background, restart, network loss, watch sync), camera (low and bright light, movement, focus, repeatability), AI (missing, noisy, conflicting data, bad timestamps, uncertainty, data leakage).
- **Cannot claim:** legal compliance or certification.

### X12. Production deployment (L)
- **What:** Google Play release path (developer account, health declaration, data safety form, privacy policy, testing rules for new accounts: **not yet checked**); iOS path (Mac, Apple Developer Program, TestFlight) if wanted; hosting that fits real users (the free test hosting is not meant for them); monitoring and backups; rollback plan.
- **Needs from you:** accounts, fees and legal sign-off, all yours to create and approve.

## 4. What you must provide or decide (nothing is needed to read this)

| # | Decision or item | Why it matters | Needed by |
|---|---|---|---|
| D1 | App route: **A** Capacitor around the web app (recommended), B fully native, C rewrite | Sets the whole app architecture | X1 |
| D2 | iOS: do you have a Mac and an iPhone, or want a cloud Mac? Accept the Apple fee? Or Android only for now (recommended until D2 is answered) | iOS cannot be built or tested without them | X1 for scope |
| D3 | Which watch and band do you own? Is the BLE heart-rate band the one used before? | Decides what can be **really** tested | X2, X4 |
| D4 | Assistant: rules and templates only (recommended), or an outside language model later | Privacy | X9 |
| D5 | Who will use it: only you and test friends, or real people or customers | Real people need e-mail identity, notice, backups, legal review first | before X10 |
| D6 | Volunteers for the camera comparison, and their written consent | Without them the camera stays "experimental, not compared" | X5 |
| D7 | Data for any machine-learning work (source, licence, consent) | Without a real target and data, no ML is built | X8 |
| D8 | A lawyer for the notice, consent and DPDP questions | Cannot be done by me | X11 |

## 5. The journey in the prompt, step by step, and what is honestly possible when this plan is finished

| Step in the prompt | State at the end of the plan | What can still block it |
|---|---|---|
| 1 Install on the phone | Android: yes (X1). iPhone: only with D2 | Mac and Apple account |
| 2 Sign in and give permissions | Yes, with a permission explanation per source | E-mail verification is separate work |
| 3 Scan and connect compatible Bluetooth devices | Android: heart-rate bands and other devices that expose standard services; list shows the registry | Not every device works; registry shows which were tested |
| 4 Connect a smartwatch or band | Through Health Connect for watches that write into it; direct maker APIs not promised | Watch must write the data; maker rules |
| 5 Open the camera scanner | Yes, labelled experimental | |
| 6 Camera pulse attempt | An estimate only when quality passes; otherwise the fixed "Unable to obtain" message | Light, motion, skin-tone evidence unknown |
| 7 Signals checked for quality | Yes (X3, X6) | |
| 8 Compare compatible measurements | Yes, with conflicts shown, never silently merged | |
| 9 Twin updates | Yes, from valid data over days | Needs days of real data |
| 10 Predictive AI analyses trends | Statistical trends and anomaly flags, with uncertainty; **no** accuracy claim | No labelled data |
| 11 Assistant explains | Yes, from the person's own stored facts | Outside model only if D4 says so |
| 12 Complete personal dashboard | Yes, after X10 | |

## 6. Suggested next step

Do **X0** first (it protects the real health data that can already be stored on the public test copy), then **X1** (the Android shell on your Pixel 7a), then **X2** with your real band. Those three produce something you can hold in your hand and test before any of the harder research modules start. The camera (X5) can start in parallel as a pure-code prototype after X3, because it needs no new hardware except volunteers.
