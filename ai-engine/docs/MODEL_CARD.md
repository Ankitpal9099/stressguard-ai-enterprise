# Model card: `personal-baseline-deviation` 1.0.0

| | |
|---|---|
| Algorithm | `ROBUST_Z_WEIGHTED`: robust z-scores against the person's own resting baseline, a fixed weighted mean, a logistic map to 0 to 100 |
| Trained on | **Nothing.** It is a fixed formula. No dataset was used to choose weights, slope or thresholds |
| Accuracy | **Not measured.** No labelled data of real people has been collected or used |
| Clinically validated | **No** (`clinicallyValidated: false`, no validation reference) |
| Intended use | Show a person how far their current resting signals are from their own usual resting state, with an explanation, for personal wellness awareness |
| Not for | Diagnosis or treatment; decisions about employment, pay, insurance, discipline or access; ranking or monitoring people without their consent; use on children; use during exercise |
| Output | `stressIndex` 0 to 100 (a wellness indicator), `level` LOW / MODERATE / HIGH, `confidence` 0 to 1 (data sufficiency), per-signal explanation |

## Inputs

Heart rate, HRV (RMSSD), respiration rate, skin temperature, electrodermal activity, and steps (only to tell rest from movement). Each record carries a source label (`MEASURED`, `USER_ENTERED`, `SIMULATED`, `UNAVAILABLE`) and optionally a quality score.

Not used: sleep, caffeine, medication, illness, menstrual cycle, time of day beyond the person's own baseline, anything the person says about their own stress. The data model has no sleep or self-report fields yet.

## Method

1. **Baseline** per signal from rest windows (at most 5 steps per minute, or activity unknown), trusted source only, quality at least 0.5, from the 28 days before the current window. Centre = median. Spread = `max(1.4826 * MAD, absolute floor, 3 % of |centre|)`. Floors: HR 2.0 bpm, HRV 4.0 ms, respiration 0.7 per min, skin temperature 0.25 degrees C, EDA 0.15 microsiemens. Minimum 100 values from at least 3 UTC days, otherwise no baseline for that signal.
2. **Current window** (default 15 minutes): the median of each signal, needing at least 3 usable records and at least 2 values per signal.
3. **Deviation.** `z = (current - centre) / spread`, clipped to plus or minus 4. Sign convention (towards arousal): HR plus, HRV minus, respiration plus, skin temperature minus, EDA plus.
4. **Combine.** `S = sum(w * z_signed) / sum(w)` over the present signals. Prior weights: HRV 0.30, HR 0.25, EDA 0.20, respiration 0.15, skin temperature 0.10. **These weights are a design choice, not fitted.**
5. **Map.** `index = 100 / (1 + exp(-1.5 * (S - 1.0)))`. A person exactly at their baseline gets about 18. LOW below 33, MODERATE below 66, HIGH from 66 (conventions, not validated).
6. **Confidence** = product of eight factors in 0 to 1: baseline values / 300, baseline days / 7, share of the prior weight that was present, mean quality (0.5 when no quality scores are given), current records / 10, movement checked (1.0) or unknown (0.8), source (measured or simulated 1.0, mixed 0.8, typed-in only 0.6), agreement between the signals (0.7 for a single signal). It is **not** a probability of being correct.
7. **Anomalies** (unsupervised, against the person's own resting history): a signal with `|z| >= 3.5`; or an unusual combination, meaning the Mahalanobis distance of the current values (covariance shrunk 10 % towards the identity) is above the 99.5th percentile of the person's own resting windows (needs 100 resting windows that have all those signals together). An anomaly says "unusual for this person at rest", not "unwell".
8. **Trend**: one point per UTC day with at least 20 resting windows (the median combined deviation of that day, mapped to the index); needs 7 such days within 10 calendar days. Direction from the Theil-Sen slope of the last 7 days (plus or minus 1 index point per day). Forecast for the next day: damped Holt smoothing (alpha 0.5, beta 0.3, phi 0.9) with an 80 % interval from the one-step errors of the person's own series.
9. **Suggestions**: fixed text chosen by rules from the level, the main contributing signals and the trend. No numbers, no medical advice; a HIGH result always points to a qualified professional.

## What was checked, and what was not

Checked (details in `documentation/TESTING.md`, section 7):
- 70 automated tests on **made-up people** (always labelled `SIMULATED`). They prove the code does what this card says, for example: no number when the baseline is too short; no number while the person is moving; typed-in values never enter the baseline; simulated and measured data are never mixed; gaps are never filled; a lower HRV raises the index; the current window never leaks into the baseline; the explanation adds up exactly; the answer is repeatable; the input is not changed.
- 12 deliberate breaks of the code (flipped sign, removed filter, wrong key accepted, ...) were each caught by at least one test.
- A script (`evaluation/simulated_sensitivity.py`, 200 made-up people) shows how the code behaves in an invented world; results are in `TESTING.md` section 7. **They are not accuracy figures.** The invented world is tidier than real life: the noise is independent from minute to minute, so a 15-minute median is far more exact than a real one.

**Not checked:**
- Anything about **real people**: sensitivity, specificity, calibration of the 0 to 100 scale or the three levels, differences by age, sex, skin tone, fitness level, medication or health condition, wrist versus chest sensors.
- Whether the prior weights, the slope or the cut-offs are sensible for real data.
- Behaviour under load, and the effect of one shared API key.

## Known limits

- A person who is often stressed at rest gets a baseline that hides it. A person whose baseline period was unusual (illness, travel) gets a distorted one.
- Movement, caffeine, heat, illness, medication and a loose strap move these signals without stress. Steps catch only some movement; without steps the engine cannot tell.
- The first days have no estimate. After a change of routine the baseline needs days to catch up.
- In the invented test world an injected change of a quarter of a full episode was already labelled MODERATE or HIGH in 92 % of made-up people, and a calm person whose whole day sat 1.5 normal spreads away from usual was labelled MODERATE or HIGH in 12 % (`TESTING.md` section 7). Real data will differ; treat the level as a prompt to look at the explanation, not as a verdict.
- The trend and the forecast are extrapolation of the person's own past and can be wrong.
- The daily roll-ups the backend keeps after about 90 days are not used; only raw summary windows are.

## Before this could be used for real people

Consent and privacy review; a data protection assessment; a labelled, consented dataset and a subject-wise evaluation (train and test on different people); calibration of the scale; a check for bias across groups; independent clinical validation if any health claim were ever to be made; per-user authentication in front of the engine; monitoring of its behaviour after release. None of this exists yet.

## Registered in the backend

Since 2026-12-26 the backend registers a **shortened copy** of this card as one row of `model_versions` (migration `V7__ai_engine_connection.sql`): name `personal-baseline-deviation`, version `1.0.0`, algorithm `ROBUST_Z_WEIGHTED`, `clinically_validated = false`, accuracy "not measured". It refuses an analysis whose answer names another model or version, or makes a clinical claim that the registry does not make. **If this method or its version changes, add a new migration with a new row; do not edit V7.**

