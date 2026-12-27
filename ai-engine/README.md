# StressGuard AI engine (Phase 4, first version)

A small web service (Python, FastAPI, NumPy) that takes a person's summary records and answers with a **wellness indicator relative to that person's own usual resting state**, an exact explanation, anomaly flags, a daily trend with a one-day forecast, and a few generic suggestions.

> **Not a medical device.** It does not diagnose anything. It has **not been validated on any person**: its accuracy is **not measured**. It must never be used for decisions about employment, pay, insurance or discipline.

## What this version is, in one paragraph

A **transparent formula, not a trained model.** Nothing is learned from data. Each signal is compared with the person's own resting baseline, the differences are combined with fixed weights, and the result is mapped to 0 to 100. The weights and thresholds are design decisions that nobody has validated. This is on purpose: no labelled data of real people exists in this project, and a model trained on made-up data would only look clever. The engine says **"not enough data" instead of guessing**.

## Status against the master prompt (Phase 4)

| Item the prompt asks for | State |
|---|---|
| Real-time stress estimation | **Built** as a request/answer service (about 30 to 60 ms for a 1,200-record request on the development PC, one request, not a load test). No streaming. |
| Personalised baseline | **Built** (robust median and spread of the person's own resting values, last 28 days). |
| Trend prediction | **Built** (daily series, damped Holt smoothing, 80 % interval, Theil-Sen slope). Needs 7 days. |
| Anomaly detection | **Built**: one signal far from normal, and an unusual combination of signals (Mahalanobis distance against the person's own resting history). |
| Model confidence | **Built**, but it is **data sufficiency and agreement between signals, not the probability of being right**. |
| Explainable AI (SHAP) | **Not built.** Instead the answer lists, per signal, its deviation, weight, contribution and index effect. For this additive formula that breakdown is exact (the contributions add up to the combined deviation; a test checks it). SHAP would only make sense for a trained model. |
| Personalised recommendations | **Built as generic, rule-based suggestions** (no numbers, no medical advice, at most 5, each marked `RULE_BASED`). |
| Model performance tracking | **Not built.** There is nothing to track without labelled data. `evaluation/simulated_sensitivity.py` checks only how the **code** behaves on made-up people. |
| Machine learning (scikit-learn, XGBoost), deep learning (PyTorch), MLflow | **Not built.** They need labelled data of real people and extra downloads. Not started. |
| Signals: HR, HRV, respiration, skin temperature, EDA, activity (steps) | **Used.** |
| Signals: resting HR, sleep duration and quality, user-reported stress | **Not used.** The data model has no sleep or self-report fields yet (the resting baseline is computed from rest windows instead). |
| Stores predictions, baselines, model versions in the database | **Not by the engine, which is stateless.** Since 2026-12-26 the Java backend calls it for one person at a time (only with two consents, only signals, answer checked) and stores the result itself in `stress_predictions`; the model card is registered in `model_versions` by a migration. `user_baselines` stays empty (the engine uses median and MAD, the table has mean and standard deviation). See `documentation/ARCHITECTURE.md` 8.1. |

## How one answer is made

1. **Refuse mixing.** `SIMULATED` records together with `MEASURED` or `USER_ENTERED` records give error `422 MIXED_SOURCES`.
2. **Split.** The current window (default 15 minutes, ends at `asOf` or at the latest record) and the history before it (up to 28 days). The current window never leaks into the baseline.
3. **Filter.** Only trusted sources (`MEASURED`; or `SIMULATED` for a simulated analysis) are used for the baseline. Typed-in values may inform the current window but **never** the baseline. Records with `qualityScore` below 0.5 are ignored and counted. `UNAVAILABLE` records are gaps: counted, never filled in.
4. **Rest only.** Baseline windows with more than 5 steps per minute are dropped. If most of the current window is movement, there is **no estimate** (`ACTIVE_DURING_WINDOW`). If steps are missing, activity is "unknown": it is allowed, but confidence is multiplied by 0.8 and the answer says so.
5. **Baseline.** Per signal: median and 1.4826 times the median absolute deviation (with a floor so a very steady signal cannot make normal noise look huge). Needs at least 100 resting values from at least 3 different days, otherwise that signal has **no baseline**. No baseline for any signal means **no score**.
6. **Score.** `z = (value - centre) / spread`, clipped to plus or minus 4, signed so that positive means towards arousal (higher heart rate, **lower** HRV, higher breathing rate, **lower** skin temperature, higher skin conductance). Combined deviation `S` = weighted mean over the signals that are present (prior weights HRV 0.30, HR 0.25, EDA 0.20, respiration 0.15, temperature 0.10, renormalised). `index = 100 / (1 + exp(-1.5 * (S - 1.0)))`. Levels: LOW below 33, MODERATE below 66, HIGH from 66. These cut-offs are conventions.
7. **Confidence** (0 to 1) is the product of: baseline length, baseline days, signal coverage, reading quality, amount of current data, whether movement could be checked, source type, and agreement between signals. The answer names the weakest factor.
8. **Explain, flag, trend, suggest.** See `docs/MODEL_CARD.md`.

Every answer carries the model card summary, the data basis (`MEASURED`, `USER_ENTERED`, `SIMULATED`, `MIXED`), the data-quality counts and a disclaimer.

## HTTP interface

| Endpoint | Auth | Purpose |
|---|---|---|
| `GET /health` | none | `status`, model name and version, and whether analysis is configured |
| `GET /v1/model` | none | the model card (intended use, training data, metrics, limitations, `clinicallyValidated`) |
| `POST /v1/analyze` | header `X-Api-Key` | one analysis |

- The key is read from the environment variable `STRESSGUARD_AI_API_KEY` (at least 32 characters) and compared in constant time. **Without a configured key the endpoint answers `503 AUTH_NOT_CONFIGURED`**: it fails closed.
- Request body: `records` (1 to 20,000 rows) and optional `windowMinutes` (5 to 120, default 15) and `asOf`. A record uses the **same field names and ranges as the backend's biometric API** (`recordedAt` with a time zone, `source`, `windowSeconds`, `heartRateBpm`, `hrvRmssdMs`, `respirationRateBpm`, `skinTemperatureC`, `edaMicrosiemens`, `steps`, `qualityScore`). A row exactly as the backend returns it (with `id`, `deviceId`, `receivedAt`) is accepted; those three fields are ignored and never repeated. Unknown fields are refused.
- Body limit about 4 MB (`413`). Errors use the backend's shape: `detail`, `status`, `title`, `code`, `requestId`, `timestamp`. A validation error names the field and the rule but **never repeats the submitted value**. Measured values are never written to the log.
- `status` is `OK` or `INSUFFICIENT_DATA`. For `INSUFFICIENT_DATA` the answer has `prediction: null` and `reasons` (for example `BASELINE_NOT_READY`, `NO_CURRENT_DATA`, `TOO_FEW_RECORDS_IN_WINDOW`, `ACTIVE_DURING_WINDOW`).

Errors: `400 VALIDATION_FAILED`, `401 UNAUTHORIZED`, `413 PAYLOAD_TOO_LARGE`, `422 MIXED_SOURCES`, `503 AUTH_NOT_CONFIGURED`, `500 INTERNAL_ERROR`.

## Run it

```powershell
cd ai-engine
python -m pip install -r requirements-dev.txt     # runtime + test packages, exact versions
python -m pytest                                  # 70 tests, no network, no database
$env:STRESSGUARD_AI_API_KEY = "<at least 32 random characters>"
python -m uvicorn stressguard_ai.api:app --port 8090
# interactive description: http://localhost:8090/docs
python evaluation/simulated_sensitivity.py 200    # how the CODE behaves on made-up people
```

Docker: `docker build -t stressguard-ai-engine .` then `docker run --rm -p 8080:8080 -e STRESSGUARD_AI_API_KEY=<key> stressguard-ai-engine`. The image runs as user 10001 and holds no data and no secret. **The Dockerfile has never been built** (no base image on the development PC yet).

**Test copy online:** `https://stressguard-ai-engine.vercel.app` (public, Vercel Hobby, Vercel's Python runtime, no database). `/health`, `/v1/model` and `/docs` can be opened by anyone; `/v1/analyze` needs a key that only Vercel holds. See `documentation/DEPLOYMENT.md` section 7. Do not send real people's data to it.

## Folder map

```
ai-engine/
├── stressguard_ai/      config, schemas, signals, baseline, scoring, anomaly, trend,
│                        recommendations, model_card, engine (orchestrator), api (FastAPI)
├── tests/               pytest; simulation.py makes MADE-UP people (always labelled SIMULATED)
├── evaluation/          simulated_sensitivity.py
├── docs/MODEL_CARD.md
├── Dockerfile, .dockerignore, .vercelignore
├── pyproject.toml       Vercel only: entrypoint and the dependency list it reads (tests keep it equal to requirements.txt)
└── requirements.txt, requirements-dev.txt, pytest.ini
```

## Limits you must know

See `docs/MODEL_CARD.md`. The short version: accuracy on people is **unknown**; a person who is often stressed at rest gets a baseline that hides it; movement, caffeine, illness and a loose strap all move these signals; the first days have no estimate; the index jumps quickly in the made-up test world (an injected change of a quarter of a "full episode" is already flagged in 92 % of made-up people), so real people will need the thresholds checked against real, consented, labelled data before anyone relies on a level; no load test was made; the service has one API key shared with its caller, not per-user authentication.
