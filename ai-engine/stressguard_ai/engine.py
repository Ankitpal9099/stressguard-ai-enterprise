"""The orchestrator: records in, one honest answer out.

Order of work (each step can end the analysis with INSUFFICIENT_DATA and a reason, never with an invented number):
 1. refuse mixed SIMULATED / real sources
 2. split the records into the current window and the history before it
 3. keep only usable records (trusted source, good quality), drop movement
 4. build the personal baseline from the history
 5. score the current window, explain it, estimate how sufficient the data is
 6. anomalies, daily trend with forecast, rule-based suggestions
"""
from __future__ import annotations

from datetime import datetime, timezone

import numpy as np

from .anomaly import combination_anomaly, metric_anomalies
from .baseline import Baseline, compute_baselines
from .config import DEFAULT_CONFIG, METRICS, WEIGHT, EngineConfig
from .model_card import DISCLAIMER, MODEL_INFO
from .recommendations import recommend
from .schemas import (AnalyzeRequest, AnalyzeResponse, Anomaly, BaselineOut, DataQuality, Explanation,
                      MetricExplanation, Prediction, Reason, Trend)
from .scoring import CurrentScore, agreement, round2, score_current
from .signals import (Table, active_mask, check_source_family, rest_mask, to_table, usable_mask)
from .trend import compute_trend


def _utc(ts: float) -> datetime:
    return datetime.fromtimestamp(ts, tz=timezone.utc)


def _basis(sources: set[str]) -> str:
    return next(iter(sources)) if len(sources) == 1 else "MIXED"


def _baseline_out(b: dict[str, Baseline], family: str) -> list[BaselineOut]:
    src = "SIMULATED" if family == "SIMULATED" else "MEASURED"
    return [BaselineOut(metric=x.metric, mean_value=round2(x.center), std_dev=round2(x.spread),
                        sample_count=x.sample_count, window_days=x.window_days, source=src)
            for x in b.values()]


def _confidence(score: CurrentScore, baselines: dict[str, Baseline], cur: Table, n_rows: int, activity_known: bool,
                basis: str, cfg: EngineConfig) -> tuple[float, str]:
    used = [m.metric for m in score.metrics]
    f_n = min(1.0, min(baselines[m].sample_count for m in used) / cfg.target_baseline_windows)
    f_days = min(1.0, min(baselines[m].days for m in used) / cfg.target_baseline_days)
    f_cov = score.weight_coverage
    q = cur.quality[~np.isnan(cur.quality)]
    f_quality = float(np.mean(q)) if q.size else 0.5
    f_current = min(1.0, n_rows / cfg.target_current_records)
    f_activity = 1.0 if activity_known else 0.8
    f_source = {"MEASURED": 1.0, "SIMULATED": 1.0, "MIXED": 0.8, "USER_ENTERED": 0.6}[basis]
    f_agree = agreement([m.z_dir for m in score.metrics])
    factors = {
        "the length of your personal baseline (number of resting values)": f_n,
        "the number of days in your baseline": f_days,
        "how many of the signals were available": f_cov,
        "the quality of the readings": f_quality,
        "the amount of data in the current window": f_current,
        "movement could not be checked": f_activity,
        "typed-in values were used": f_source,
        "the signals disagree or only one signal is available": f_agree,
    }
    value = 1.0
    for f in factors.values():
        value *= f
    weakest = min(factors, key=factors.get)
    return float(np.clip(value, 0.0, 1.0)), weakest


def _insufficient(reasons: list[Reason], baselines: list[BaselineOut], dq: DataQuality, trend: Trend | None = None) -> AnalyzeResponse:
    return AnalyzeResponse(
        status="INSUFFICIENT_DATA", reasons=reasons, model=MODEL_INFO, prediction=None, baselines=baselines,
        anomalies=[], trend=trend or Trend(status="INSUFFICIENT_DATA", reasons=[]), recommendations=[],
        data_quality=dq, disclaimer=DISCLAIMER)


def analyze(req: AnalyzeRequest, cfg: EngineConfig = DEFAULT_CONFIG) -> AnalyzeResponse:
    family = check_source_family(req.records)               # may raise MixedSourcesError
    t = to_table(req.records)
    total = len(t)

    as_of = req.as_of.astimezone(timezone.utc).timestamp() if req.as_of else float(t.end.max())
    w_end = as_of
    w_start = as_of - req.window_minutes * 60.0
    in_window = (t.end > w_start) & (t.start < w_end)
    in_history = (t.end <= w_start) & (t.start >= w_start - cfg.baseline_days * 86400.0)

    cur_all = t.take(in_window)
    gaps = int((cur_all.source == "UNAVAILABLE").sum())
    trusted_cur = usable_mask(cur_all, cfg, for_baseline=False, family=family)
    real_sources = np.isin(cur_all.source, ("SIMULATED",) if family == "SIMULATED" else ("MEASURED", "USER_ENTERED"))
    low_quality = int((real_sources & ~trusted_cur).sum())
    cur_used = cur_all.take(trusted_cur)

    hist_all = t.take(in_history)
    hist_ok = usable_mask(hist_all, cfg, for_baseline=True, family=family) & rest_mask(hist_all, cfg)
    hist = hist_all.take(hist_ok)
    baselines, base_reasons = compute_baselines(hist, cfg)
    baseline_rows = _baseline_out(baselines, family)

    active = active_mask(cur_used, cfg)
    cur_rest = cur_used.take(~active)
    has_value = np.zeros(len(cur_rest), dtype=bool)
    for m in METRICS:
        has_value |= ~np.isnan(cur_rest.values[m])
    n_rows = int(has_value.sum())
    activity_known = bool(len(cur_rest) > 0 and not np.isnan(cur_rest.steps_per_min).any())

    dq = DataQuality(records_received=total, records_in_window=len(cur_all), records_used_in_window=n_rows,
                     gaps_in_window=gaps, ignored_low_quality=low_quality, activity_known=activity_known,
                     baseline_records_used=len(hist))

    # ---- why not? (the first reason that applies ends the analysis, the rest of the reasons are listed too)
    reasons: list[Reason] = []
    if len(cur_all) == 0:
        reasons.append(Reason(code="NO_CURRENT_DATA", message="there are no records in the current window"))
    elif len(cur_used) > 0 and float(active.mean()) > 0.5:
        reasons.append(Reason(code="ACTIVE_DURING_WINDOW",
                              message="the person was moving during most of the window; heart-rate related signals "
                                      "are confounded by movement, so no estimate is made"))
    elif n_rows < cfg.min_current_records:
        reasons.append(Reason(code="TOO_FEW_RECORDS_IN_WINDOW",
                              message=f"{n_rows} usable record(s) with values in the current window; "
                                      f"at least {cfg.min_current_records} are needed"
                                      + (f" ({gaps} gap(s), {low_quality} low-quality record(s) were ignored)" if gaps or low_quality else "")))
    if not baselines:
        detail = "; ".join(f"{m}: {r}" for m, r in base_reasons.items())
        reasons.append(Reason(code="BASELINE_NOT_READY", message="no personal baseline can be built yet (" + detail + ")"))
    if reasons:
        trend = compute_trend(hist, baselines, cfg) if baselines else None
        return _insufficient(reasons, baseline_rows, dq, trend)

    score = score_current(cur_rest.take(has_value), baselines, cfg)
    if score is None:
        detail = "; ".join(f"{m}: {r}" for m, r in score_current_ignored(cur_rest.take(has_value), baselines, cfg).items())
        return _insufficient([Reason(code="NO_USABLE_METRICS", message="no metric could be scored (" + detail + ")")],
                             baseline_rows, dq, compute_trend(hist, baselines, cfg))

    rows = cur_rest.take(has_value)
    used_metrics = [m.metric for m in score.metrics]
    contributing = np.zeros(len(rows), dtype=bool)
    for m in used_metrics:
        contributing |= ~np.isnan(rows.values[m])
    rows = rows.take(contributing)
    basis = _basis(set(rows.source.tolist()))
    confidence, weakest = _confidence(score, baselines, rows, len(rows), activity_known, basis, cfg)

    notes = [f"Confidence is limited most by: {weakest}."] if confidence < 0.7 else []
    if not activity_known:
        notes.append("Movement could not be checked (no step count for some records): heart-rate related signals may be affected by movement.")
    if len(score.metrics) == 1:
        notes.append("Only one signal was available, so it could not be cross-checked.")
    if basis == "SIMULATED":
        notes.append("All inputs are SIMULATED demo data: this result only shows that the software works.")
    if basis in ("USER_ENTERED", "MIXED"):
        notes.append("Some values were typed in by the person and were not measured by a device.")

    explanation = Explanation(
        method="Each signal is compared with the person's own resting baseline (robust z-score). The deviations, "
               "signed so that positive means towards arousal, are combined with fixed prior weights and mapped to 0-100.",
        combined_deviation=round2(score.combined_deviation),
        metrics=[MetricExplanation(
            metric=m.metric, unit=m.unit, current_value=round2(m.value), baseline_center=round2(m.center),
            baseline_spread=round2(m.spread), deviation_z=round2(m.z), stress_direction_z=round2(m.z_dir),
            weight=round2(m.weight), contribution=round2(m.contribution), index_effect=round2(m.index_effect))
            for m in sorted(score.metrics, key=lambda x: abs(x.contribution), reverse=True)],
        ignored_metrics=[Reason(code="METRIC_NOT_USED", message=f"{m}: {r}") for m, r in score.ignored.items()],
        notes=notes)

    prediction = Prediction(
        stress_index=round2(score.index), level=score.level, confidence=round2(confidence), data_basis=basis,
        input_record_count=len(rows), window_start=_utc(float(rows.start.min())), window_end=_utc(float(rows.end.max())),
        explanation=explanation)

    anomalies: list[Anomaly] = metric_anomalies(score, cfg)
    combo, _skipped = combination_anomaly(score, hist, baselines, cfg)
    if combo is not None:
        anomalies.append(combo)
    trend = compute_trend(hist, baselines, cfg)
    recs = recommend(score, trend, activity_known)

    return AnalyzeResponse(status="OK", reasons=[], model=MODEL_INFO, prediction=prediction, baselines=baseline_rows,
                           anomalies=anomalies, trend=trend, recommendations=recs, data_quality=dq, disclaimer=DISCLAIMER)


def score_current_ignored(cur: Table, baselines: dict[str, Baseline], cfg: EngineConfig) -> dict[str, str]:
    """The reasons per metric for a window that could not be scored (used for the message only)."""
    out: dict[str, str] = {}
    for m in METRICS:
        v = cur.values[m]
        n = int((~np.isnan(v)).sum())
        if n == 0:
            out[m] = "not reported"
        elif m not in baselines:
            out[m] = "no baseline yet"
        elif n < cfg.min_values_per_metric:
            out[m] = f"only {n} value"
    return out
