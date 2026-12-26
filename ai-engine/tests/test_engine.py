"""End-to-end behaviour of the engine on MADE-UP people (see simulation.py). These tests show that the code does
what the design says. They do not show that the engine is right about real people."""
from __future__ import annotations

import copy
from datetime import timedelta

import pytest

from stressguard_ai.engine import analyze
from stressguard_ai.schemas import AnalyzeRequest, Record, Source
from stressguard_ai.signals import MixedSourcesError

import simulation as sim

END = sim.end_of_history()


def run(records, **kw):
    return analyze(AnalyzeRequest(records=records, **kw))


def calm_request(**kw):
    return sim.history() + sim.current_window(END, stress=0.0, **kw)


def test_calm_person_gets_a_low_index_with_everything_labelled():
    r = run(calm_request())
    assert r.status == "OK" and r.prediction is not None
    p = r.prediction
    assert p.level == "LOW" and p.stress_index < 25
    assert p.data_basis == "SIMULATED"                       # never MEASURED for simulated input
    assert {b.metric for b in r.baselines} == {"HEART_RATE", "HRV_RMSSD", "RESPIRATION_RATE", "SKIN_TEMPERATURE", "EDA"}
    assert all(b.source == "SIMULATED" for b in r.baselines)
    assert r.model.clinically_validated is False and r.model.metrics["accuracy"] == "not measured"
    assert "not a medical device" in r.disclaimer
    assert 0 <= p.confidence <= 1 and p.input_record_count >= 3


def test_an_injected_episode_raises_the_index_and_the_explanation_names_the_drivers():
    calm = run(calm_request()).prediction
    r = run(sim.history() + sim.current_window(END, stress=1.0))
    p = r.prediction
    assert p.stress_index > calm.stress_index + 40
    assert p.level == "HIGH"
    top = [m.metric for m in p.explanation.metrics[:3]]
    assert set(top) <= {"HEART_RATE", "HRV_RMSSD", "EDA", "RESPIRATION_RATE", "SKIN_TEMPERATURE"}
    # contributions add up exactly to the combined deviation (an exact explanation of this model)
    assert sum(m.contribution for m in p.explanation.metrics) == pytest.approx(p.explanation.combined_deviation, abs=0.05)
    assert sum(m.weight for m in p.explanation.metrics) == pytest.approx(1.0, abs=0.02)
    assert all(m.index_effect > 0 for m in p.explanation.metrics if m.contribution > 0.3)
    assert any(rec.category == "BREATHING" for rec in r.recommendations)


def test_a_mild_episode_lands_between_calm_and_strong():
    calm = run(calm_request()).prediction.stress_index
    mild = run(sim.history() + sim.current_window(END, stress=0.5)).prediction.stress_index
    strong = run(sim.history() + sim.current_window(END, stress=1.0)).prediction.stress_index
    assert calm < mild < strong


def test_too_little_history_gives_no_number():
    r = run(sim.history(days=1, per_day=40) + sim.current_window(sim.end_of_history(days=1, per_day=40)))
    assert r.status == "INSUFFICIENT_DATA" and r.prediction is None
    assert any(x.code == "BASELINE_NOT_READY" for x in r.reasons)
    assert r.baselines == [] and r.recommendations == []


def test_enough_values_but_too_few_days_gives_no_number():
    h = sim.history(days=2, per_day=300, spacing_min=2)
    r = run(h + sim.current_window(sim.end_of_history(days=2, per_day=300, spacing_min=2)))
    assert r.status == "INSUFFICIENT_DATA"
    assert "different days" in r.reasons[0].message


def test_movement_means_no_estimate():
    r = run(sim.history() + sim.current_window(END, stress=0.2, steps_per_min=70))
    assert r.status == "INSUFFICIENT_DATA" and r.prediction is None
    assert r.reasons[0].code == "ACTIVE_DURING_WINDOW"
    assert len(r.baselines) == 5                                  # the baseline itself is still reported


def test_movement_in_history_is_kept_out_of_the_baseline():
    quiet = sim.history()
    walking = sim.history(seed=7, days=3, per_day=100)
    walking = [Record(**{**w.model_dump(), "steps": 90, "heart_rate_bpm": 120.0}) for w in walking]
    base = {b.metric: b for b in run(quiet + sim.current_window(END)).baselines}
    mixed = {b.metric: b for b in run(quiet + walking + sim.current_window(END)).baselines}
    assert mixed["HEART_RATE"].mean_value == pytest.approx(base["HEART_RATE"].mean_value, abs=0.01)


def test_unknown_activity_is_allowed_but_lowers_confidence_and_says_so():
    known = run(sim.history() + sim.current_window(END, steps_per_min=1)).prediction
    unknown = run(sim.history(steps=None) + sim.current_window(END, steps_per_min=None)).prediction
    assert unknown.confidence < known.confidence
    assert any("Movement could not be checked" in n for n in unknown.explanation.notes)


def test_simulated_and_measured_are_never_mixed():
    with pytest.raises(MixedSourcesError):
        run(sim.history() + sim.current_window(END, source=Source.MEASURED))


def test_measured_input_is_labelled_measured_and_uses_only_measured_history():
    # test fixture: labelled MEASURED only to exercise the real-data branch of the code
    r = run(sim.history(source=Source.MEASURED) + sim.current_window(END, source=Source.MEASURED))
    assert r.prediction.data_basis == "MEASURED"
    assert all(b.source == "MEASURED" for b in r.baselines)


def test_typed_in_values_never_enter_the_baseline():
    r = run(sim.history(source=Source.USER_ENTERED) + sim.current_window(END, source=Source.USER_ENTERED))
    assert r.status == "INSUFFICIENT_DATA"
    assert r.reasons[-1].code == "BASELINE_NOT_READY"


def test_typed_in_current_values_with_measured_history_are_labelled_and_lower_confidence():
    base = sim.history(source=Source.MEASURED)
    measured = run(base + sim.current_window(END, source=Source.MEASURED)).prediction
    typed = run(base + sim.current_window(END, source=Source.USER_ENTERED, steps_per_min=None, quality=None)).prediction
    assert typed.data_basis == "USER_ENTERED"
    assert typed.confidence < measured.confidence
    assert any("typed in" in n for n in typed.explanation.notes)
    mixed_window = sim.current_window(END, minutes=8, source=Source.MEASURED, seed=3) + \
        sim.current_window(END - timedelta(minutes=8), minutes=8, source=Source.USER_ENTERED, seed=4, steps_per_min=None, quality=None)
    assert run(base + mixed_window).prediction.data_basis == "MIXED"


def test_gaps_are_counted_and_never_filled_in():
    window = sim.current_window(END, minutes=15)
    gaps = [Record(recorded_at=END - timedelta(minutes=i), source=Source.UNAVAILABLE) for i in range(1, 16)]
    only_gaps = run(sim.history() + gaps)
    assert only_gaps.status == "INSUFFICIENT_DATA" and only_gaps.prediction is None
    assert only_gaps.data_quality.gaps_in_window == 15
    some = run(sim.history() + window[:5] + [Record(recorded_at=END - timedelta(minutes=9), source=Source.UNAVAILABLE)])
    assert some.data_quality.gaps_in_window == 1 and some.status == "OK"


def test_gaps_do_not_hide_movement():
    # 4 walking readings, 3 quiet readings, 8 gaps. Walking is 4 of the 7 REAL readings (more than half), so there must be
    # no estimate. If the gaps were counted as readings, walking would look like 4 of 15 and a number would be invented.
    walking = sim.current_window(END - timedelta(minutes=11), minutes=4, steps_per_min=90, seed=1)
    quiet = sim.current_window(END, minutes=3, seed=2)
    gaps = [Record(recorded_at=END - timedelta(minutes=m), source=Source.UNAVAILABLE) for m in range(4, 12)]
    r = run(sim.history() + walking + quiet + gaps)
    assert r.status == "INSUFFICIENT_DATA" and r.prediction is None
    assert r.reasons[0].code == "ACTIVE_DURING_WINDOW"
    assert r.data_quality.gaps_in_window == 8


def test_low_quality_readings_are_ignored_and_counted():
    bad = sim.current_window(END, stress=1.0, quality=0.2)
    r = run(sim.history() + bad)
    assert r.status == "INSUFFICIENT_DATA"
    assert r.data_quality.ignored_low_quality == 15


def test_the_current_window_never_leaks_into_the_baseline():
    h = sim.history()
    a = run(h + sim.current_window(END, stress=0.0)).baselines
    b = run(h + sim.current_window(END, stress=1.0)).baselines
    assert [x.model_dump() for x in a] == [x.model_dump() for x in b]


def test_same_input_same_output_and_input_is_not_changed():
    recs = calm_request()
    before = copy.deepcopy([r.model_dump() for r in recs])
    one = run(recs).model_dump_json()
    two = run(recs).model_dump_json()
    assert one == two
    assert [r.model_dump() for r in recs] == before


def test_as_of_ignores_records_after_it():
    h = sim.history()
    early = sim.START + timedelta(days=4, hours=12)           # the middle of day 5, when readings exist every 5 minutes
    cur_late = sim.current_window(END, stress=1.0)
    r = run(h + cur_late, as_of=early)
    # at `early` the person was resting in the history, so there is a calm result, not the later episode
    assert r.prediction is not None and r.prediction.level == "LOW"
    assert r.prediction.window_end <= early
    # and a moment with no readings at all gives no number, not a guess
    assert run(h, as_of=sim.START + timedelta(days=4, hours=22)).reasons[0].code == "NO_CURRENT_DATA"


def test_confidence_grows_with_a_longer_baseline_and_with_more_signals():
    short = run(sim.history(days=4) + sim.current_window(sim.end_of_history(days=4))).prediction
    long = run(sim.history(days=8) + sim.current_window(END)).prediction
    assert short.confidence < long.confidence
    hr_only = run(sim.history(metrics=("hr",)) + sim.current_window(END, metrics=("hr",))).prediction
    assert hr_only.confidence < long.confidence * 0.5
    assert any("Only one signal" in n for n in hr_only.explanation.notes)


def test_a_missing_signal_is_listed_as_ignored_not_invented():
    r = run(sim.history() + sim.current_window(END, metrics=("hr", "hrv")))
    ignored = " ".join(x.message for x in r.prediction.explanation.ignored_metrics)
    assert "EDA" in ignored and "RESPIRATION_RATE" in ignored and "SKIN_TEMPERATURE" in ignored
    assert {m.metric for m in r.prediction.explanation.metrics} == {"HEART_RATE", "HRV_RMSSD"}


def test_a_single_extreme_signal_is_flagged_as_an_anomaly():
    rec = sim.current_window(END, stress=0.0)
    spiked = [Record(**{**x.model_dump(), "heart_rate_bpm": 140.0}) for x in rec]
    r = run(sim.history() + spiked)
    a = [x for x in r.anomalies if x.kind == "METRIC"]
    assert a and a[0].metric == "HEART_RATE" and a[0].direction == "HIGH"
    assert "harmless" in a[0].message


def test_calm_person_has_no_anomaly():
    assert run(calm_request()).anomalies == []


def test_an_unusual_combination_is_flagged_even_when_no_single_signal_is_extreme():
    # a person whose heart rate and HRV are strongly opposed (common). Both HIGH together is unusual for them.
    import numpy as np
    from datetime import datetime, timezone
    rng = np.random.default_rng(5)
    start = datetime(2026, 12, 1, tzinfo=timezone.utc)
    recs = []
    for i in range(1000):
        f = rng.normal()
        recs.append(Record(recorded_at=start + timedelta(days=i // 150, hours=7, minutes=(i % 150) * 5), source=Source.SIMULATED,
                           quality_score=0.9, steps=1,
                           heart_rate_bpm=float(70 + 4 * (0.9 * f + 0.2 * rng.normal())),
                           hrv_rmssd_ms=float(45 - 8 * (0.9 * f + 0.2 * rng.normal()))))
    end = start + timedelta(days=7, hours=12)
    cur = [Record(recorded_at=end - timedelta(minutes=15 - i), source=Source.SIMULATED, quality_score=0.9, steps=1,
                  heart_rate_bpm=float(70 + 4 * 1.9 + rng.normal(0, 0.3)), hrv_rmssd_ms=float(45 + 8 * 1.9 + rng.normal(0, 0.3)))
           for i in range(15)]
    r = run(recs + cur)
    assert r.status == "OK"
    assert not [x for x in r.anomalies if x.kind == "METRIC"]
    assert [x for x in r.anomalies if x.kind == "COMBINATION"]


def test_data_quality_counts():
    r = run(calm_request())
    dq = r.data_quality
    assert dq.records_received == len(calm_request())
    assert dq.records_in_window == 15 and dq.records_used_in_window == 15 and dq.activity_known is True
    assert dq.baseline_records_used > 1000
