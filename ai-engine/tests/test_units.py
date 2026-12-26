"""Small, focused tests of each building block."""
from __future__ import annotations

import re
from datetime import datetime, timedelta, timezone

import numpy as np
import pytest
from pydantic import ValidationError

from stressguard_ai.baseline import compute_baselines, robust_center_spread
from stressguard_ai.config import DEFAULT_CONFIG as CFG, DIRECTION, METRICS, WEIGHT
from stressguard_ai.model_card import DISCLAIMER, MODEL_INFO
from stressguard_ai.recommendations import recommend
from stressguard_ai.schemas import AnalyzeRequest, Record, Source, Trend
from stressguard_ai.scoring import (CurrentScore, agreement, index_from_deviation, level_from_index, score_current)
from stressguard_ai.signals import to_table
from stressguard_ai.trend import compute_trend, holt_damped, theil_sen_slope

import simulation as sim

T0 = datetime(2026, 12, 25, 10, 0, tzinfo=timezone.utc)


# ------------------------------------------------------------------ schemas
def test_record_accepts_the_backends_camel_case_names():
    r = Record.model_validate({"recordedAt": "2026-12-25T10:00:00Z", "source": "MEASURED", "heartRateBpm": 72,
                               "hrvRmssdMs": 41.5, "respirationRateBpm": 14.2, "skinTemperatureC": 33.7,
                               "edaMicrosiemens": 3.25, "steps": 12, "qualityScore": 0.9, "windowSeconds": 60})
    assert r.heart_rate_bpm == 72 and r.window_seconds == 60


def test_a_row_exactly_as_the_backend_returns_it_is_accepted_and_the_extra_fields_change_nothing():
    # shape of the backend's BiometricResponse (list endpoint): id, deviceId and receivedAt come with every row
    row = {"id": "7b0f6d5e-2f0e-4a3b-9d5b-0a1c2d3e4f50", "recordedAt": "2026-12-25T10:00:00Z", "windowSeconds": 60,
           "source": "MEASURED", "deviceId": "1f2e3d4c-5b6a-4789-8abc-def012345678", "heartRateBpm": 72, "hrvRmssdMs": 41.5,
           "respirationRateBpm": 14.2, "skinTemperatureC": 33.7, "edaMicrosiemens": 3.25, "steps": 12, "qualityScore": 0.9,
           "receivedAt": "2026-12-25T10:01:02Z"}
    r = Record.model_validate(row)
    bare = Record.model_validate({k: v for k, v in row.items() if k not in ("id", "deviceId", "receivedAt")})
    t1, t2 = to_table([r]), to_table([bare])
    assert t1.values["HEART_RATE"][0] == t2.values["HEART_RATE"][0] and t1.start[0] == t2.start[0]
    # the answer never repeats the ids, and is identical with or without them
    from stressguard_ai.engine import analyze
    plain = sim.history() + sim.current_window(sim.end_of_history())
    tagged = [Record(**{**x.model_dump(), "id": f"ROW-ID-{i}", "device_id": f"DEVICE-ID-{i}", "received_at": x.recorded_at})
              for i, x in enumerate(plain)]
    out = analyze(AnalyzeRequest(records=tagged)).model_dump_json()
    assert "ROW-ID" not in out and "DEVICE-ID" not in out
    assert out == analyze(AnalyzeRequest(records=plain)).model_dump_json()


@pytest.mark.parametrize("field,value", [("heartRateBpm", 19), ("heartRateBpm", 251), ("hrvRmssdMs", -1), ("hrvRmssdMs", 501),
                                          ("respirationRateBpm", 1), ("skinTemperatureC", 46), ("edaMicrosiemens", 201),
                                          ("steps", 20001), ("qualityScore", 1.1), ("windowSeconds", 0), ("windowSeconds", 3601)])
def test_ranges_are_the_backends_ranges(field, value):
    with pytest.raises(ValidationError):
        Record.model_validate({"recordedAt": "2026-12-25T10:00:00Z", "source": "MEASURED", field: value})


def test_a_time_without_a_zone_is_refused():
    with pytest.raises(ValidationError):
        Record.model_validate({"recordedAt": "2026-12-25T10:00:00", "source": "MEASURED", "heartRateBpm": 70})
    with pytest.raises(ValidationError):
        AnalyzeRequest.model_validate({"records": [{"recordedAt": "2026-12-25T10:00:00Z", "source": "MEASURED", "heartRateBpm": 70}],
                                       "asOf": "2026-12-25T10:00:00"})


def test_a_gap_cannot_carry_values_and_unknown_fields_are_refused():
    with pytest.raises(ValidationError):
        Record.model_validate({"recordedAt": "2026-12-25T10:00:00Z", "source": "UNAVAILABLE", "heartRateBpm": 70})
    with pytest.raises(ValidationError):
        Record.model_validate({"recordedAt": "2026-12-25T10:00:00Z", "source": "MEASURED", "heartRateBpm": 70, "stressLevel": 9})
    assert Record.model_validate({"recordedAt": "2026-12-25T10:00:00Z", "source": "UNAVAILABLE"}).source == Source.UNAVAILABLE


def test_the_request_needs_records_and_a_sane_window():
    with pytest.raises(ValidationError):
        AnalyzeRequest.model_validate({"records": []})
    rec = {"recordedAt": "2026-12-25T10:00:00Z", "source": "MEASURED", "heartRateBpm": 70}
    for w in (4, 121):
        with pytest.raises(ValidationError):
            AnalyzeRequest.model_validate({"records": [rec], "windowMinutes": w})


# ------------------------------------------------------------------ baseline
def test_baseline_is_robust_to_a_few_extreme_values():
    rng = np.random.default_rng(1)
    clean = rng.normal(70, 3, 1000)
    dirty = clean.copy()
    dirty[:50] = 190.0                                   # 5 % nonsense
    c1, s1 = robust_center_spread(clean, "HEART_RATE")
    c2, s2 = robust_center_spread(dirty, "HEART_RATE")
    assert abs(c1 - c2) < 0.5 and abs(s1 - s2) < 0.7


def test_a_very_steady_signal_still_gets_a_minimum_spread():
    _, spread = robust_center_spread(np.full(500, 60.0), "HEART_RATE")
    assert spread >= 2.0
    _, spread = robust_center_spread(np.full(500, 0.2), "EDA")
    assert spread >= 0.15


def test_baseline_needs_enough_values_and_enough_days():
    t = to_table(sim.history(days=8, per_day=150))
    b, why = compute_baselines(t, CFG)
    assert set(b) == set(METRICS) and not why
    few = to_table(sim.history(days=8, per_day=10))               # 80 values: below the minimum of 100
    b, why = compute_baselines(few, CFG)
    assert not b and "only 80" in why["HEART_RATE"]
    one_day = to_table(sim.history(days=1, per_day=400, spacing_min=1))
    b, why = compute_baselines(one_day, CFG)
    assert not b and "day(s)" in why["HEART_RATE"]


# ------------------------------------------------------------------ scoring
def _baselines():
    t = to_table(sim.history())
    b, _ = compute_baselines(t, CFG)
    return b


def _window(**values):
    recs = [Record(recorded_at=T0 + timedelta(minutes=i), source=Source.SIMULATED, quality_score=0.9, steps=0, **values) for i in range(5)]
    return to_table(recs)


def test_at_the_baseline_the_index_is_low_and_directions_are_right():
    b = _baselines()
    base = {k: b[m].center for k, m in (("heart_rate_bpm", "HEART_RATE"), ("hrv_rmssd_ms", "HRV_RMSSD"),
                                          ("respiration_rate_bpm", "RESPIRATION_RATE"), ("skin_temperature_c", "SKIN_TEMPERATURE"),
                                          ("eda_microsiemens", "EDA"))}
    at = score_current(_window(**base), b, CFG)
    assert at.index < 20 and at.level == "LOW" and abs(at.combined_deviation) < 0.01

    def moved(field, metric, sign):
        v = dict(base)
        v[field] = base[field] + sign * 3 * b[metric].spread
        return score_current(_window(**v), b, CFG)

    assert moved("heart_rate_bpm", "HEART_RATE", +1).index > at.index          # higher HR: more arousal
    assert moved("heart_rate_bpm", "HEART_RATE", -1).index < at.index
    assert moved("hrv_rmssd_ms", "HRV_RMSSD", -1).index > at.index             # LOWER HRV: more arousal
    assert moved("hrv_rmssd_ms", "HRV_RMSSD", +1).index < at.index
    assert moved("eda_microsiemens", "EDA", +1).index > at.index
    assert moved("skin_temperature_c", "SKIN_TEMPERATURE", -1).index > at.index  # LOWER skin temperature
    assert moved("respiration_rate_bpm", "RESPIRATION_RATE", +1).index > at.index


def test_index_is_bounded_monotonic_and_levels_follow_it():
    s = np.linspace(-10, 10, 201)
    idx = index_from_deviation(s, CFG)
    assert idx.min() >= 0 and idx.max() <= 100 and np.all(np.diff(idx) > 0)
    assert level_from_index(10, CFG) == "LOW" and level_from_index(40, CFG) == "MODERATE" and level_from_index(80, CFG) == "HIGH"


def test_one_wild_value_cannot_dominate_because_z_is_clipped():
    b = _baselines()
    w = _window(heart_rate_bpm=250.0, hrv_rmssd_ms=b["HRV_RMSSD"].center)     # 250 bpm is the largest value the API accepts
    sc = score_current(w, b, CFG)
    assert (250.0 - b["HEART_RATE"].center) / b["HEART_RATE"].spread > 20       # the raw distance is huge ...
    assert max(abs(m.z) for m in sc.metrics) == CFG.z_clip                      # ... but its effect is capped


def test_a_metric_with_one_value_only_is_not_used():
    b = _baselines()
    recs = [Record(recorded_at=T0, source=Source.SIMULATED, quality_score=0.9, steps=0, heart_rate_bpm=80, hrv_rmssd_ms=40),
            Record(recorded_at=T0 + timedelta(minutes=1), source=Source.SIMULATED, quality_score=0.9, steps=0, hrv_rmssd_ms=41),
            Record(recorded_at=T0 + timedelta(minutes=2), source=Source.SIMULATED, quality_score=0.9, steps=0, hrv_rmssd_ms=39)]
    sc = score_current(to_table(recs), b, CFG)
    assert [m.metric for m in sc.metrics] == ["HRV_RMSSD"]
    assert "HEART_RATE" in sc.ignored and "only 1 value" in sc.ignored["HEART_RATE"]


def test_weights_sum_to_one_and_every_metric_has_a_direction():
    assert sum(WEIGHT.values()) == pytest.approx(1.0)
    assert set(DIRECTION) == set(METRICS) == set(WEIGHT)


def test_agreement_is_lower_when_signals_disagree():
    assert agreement([1.0, 1.1, 0.9]) > agreement([3.0, -3.0, 0.0])
    assert agreement([2.0]) == 0.7


# ------------------------------------------------------------------ trend
def _history_with_levels(day_levels):
    """History where each day has a different amount of 'stress' on the made-up person."""
    from stressguard_ai.schemas import Record as R
    rng = np.random.default_rng(3)
    out = []
    for d, lvl in enumerate(day_levels):
        for i in range(60):
            at = sim.START + timedelta(days=d, hours=8, minutes=i * 5)
            v = sim._values(rng, sim.PROFILE, lvl, 0.0, at.hour)
            out.append(R(recorded_at=at, source=Source.SIMULATED, quality_score=0.9, steps=1, **v))
    return out


def test_a_rising_pattern_is_found_and_the_forecast_is_bounded():
    levels = [0, 0, 0, 0, 0, 0, 0, 0, 0.1, 0.2, 0.35, 0.5, 0.65, 0.8]
    hist = to_table(_history_with_levels(levels))
    base_rows = to_table(sim.history(days=8))        # a calm baseline from other days
    # the baseline comes from the first 8 calm days of the same history
    b, _ = compute_baselines(hist.take(hist.days < hist.days.min() + 8), CFG)
    tr = compute_trend(hist, b, CFG)
    assert tr.status == "OK" and tr.direction == "RISING" and tr.slope_per_day > 1
    assert 0 <= tr.forecast.low <= tr.forecast.stress_index <= tr.forecast.high <= 100
    assert tr.forecast.stress_index > tr.points[0].stress_index
    assert tr.forecast.day > tr.points[-1].day


def test_a_flat_pattern_is_stable():
    hist = to_table(_history_with_levels([0.0] * 12))
    b, _ = compute_baselines(hist, CFG)
    tr = compute_trend(hist, b, CFG)
    assert tr.status == "OK" and tr.direction == "STABLE"


def test_too_few_days_or_far_apart_days_give_no_trend():
    hist = to_table(_history_with_levels([0.0] * 5))
    b, _ = compute_baselines(hist, CFG)
    tr = compute_trend(hist, b, CFG)
    assert tr.status == "INSUFFICIENT_DATA" and tr.reasons[0].code == "TREND_TOO_FEW_DAYS" and tr.forecast is None
    assert compute_trend(hist, {}, CFG).reasons[0].code == "NO_BASELINE"


def test_holt_and_theil_sen_basics():
    f, err = holt_damped(np.full(10, 40.0), 0.5, 0.3, 0.9)
    assert f == pytest.approx(40.0) and np.allclose(err, 0)
    assert theil_sen_slope(np.arange(10) * 2.0) == pytest.approx(2.0)
    up, _ = holt_damped(np.arange(10) * 3.0, 0.5, 0.3, 0.9)
    assert up > 27.0


# ------------------------------------------------------------------ recommendations and the model card
def _score(level, contribs):
    from stressguard_ai.scoring import MetricScore
    ms = [MetricScore(m, "u", 1, 1, 1, c, c, 0.3, c, 1) for m, c in contribs.items()]
    return CurrentScore(1.0, 80.0 if level == "HIGH" else 45.0 if level == "MODERATE" else 10.0, level, ms, {}, 1.0)


def test_recommendations_are_generic_and_never_contain_a_number():
    cases = [_score("HIGH", {"HEART_RATE": 1.5, "HRV_RMSSD": 1.2}), _score("MODERATE", {"EDA": 1.0}),
             _score("MODERATE", {"HRV_RMSSD": 1.0}), _score("LOW", {"HEART_RATE": 0.1})]
    trend = Trend(status="OK", direction="RISING")
    for sc in cases:
        for rec in recommend(sc, trend, True) + recommend(sc, Trend(status="INSUFFICIENT_DATA"), False):
            assert not re.search(r"\d", rec.title + rec.body), rec
            assert rec.origin == "RULE_BASED"


def test_no_score_no_recommendation_and_high_always_points_to_a_professional():
    assert recommend(None, Trend(status="INSUFFICIENT_DATA"), True) == []
    assert recommend(_score("LOW", {"HEART_RATE": 0.1}), Trend(status="INSUFFICIENT_DATA"), True) == []
    high = recommend(_score("HIGH", {"HEART_RATE": 1.5}), Trend(status="INSUFFICIENT_DATA"), True)
    assert any("professional" in r.title for r in high)


def test_the_model_card_makes_no_claim_it_cannot_back():
    assert MODEL_INFO.clinically_validated is False and MODEL_INFO.validation_reference is None
    assert MODEL_INFO.metrics["accuracy"] == "not measured"
    assert "Nothing was fitted" in MODEL_INFO.training_data
    text = " ".join(MODEL_INFO.limitations) + DISCLAIMER + MODEL_INFO.intended_use
    for banned in ("clinically proven", "medical-grade", "diagnoses", "accurate to"):
        assert banned not in text.lower()
    assert len(MODEL_INFO.limitations) >= 8 and len(MODEL_INFO.algorithm) <= 32
