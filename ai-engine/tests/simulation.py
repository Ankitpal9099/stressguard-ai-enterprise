"""TEST FIXTURES ONLY: made-up people for testing the software.

Everything here is invented. It is used to check that the code behaves as designed (does it find an injected
change? does it refuse too little data?). It says NOTHING about how well the engine works on real people, and it
must never be sent to anyone as if it were a measurement. The default label is SIMULATED.
"""
from __future__ import annotations

from datetime import datetime, timedelta, timezone

import numpy as np

from stressguard_ai.schemas import Record, Source

# a typical resting profile; "episode" is how far each signal moves at stress = 1.0 (made up, for tests)
PROFILE = {
    "hr": 68.0, "hrv": 45.0, "resp": 14.0, "temp": 33.5, "eda": 2.0,
    "hr_sd": 3.0, "hrv_sd": 7.0, "resp_sd": 0.8, "temp_sd": 0.3, "eda_sd": 0.3,
    "episode": {"hr": +15.0, "hrv": -22.0, "resp": +3.5, "temp": -1.2, "eda": +1.8},
}
START = datetime(2026, 12, 1, 0, 0, tzinfo=timezone.utc)


def _values(rng: np.random.Generator, p: dict, stress: float, day_shift: float = 0.0, hour: float = 12.0) -> dict:
    circ = np.sin((hour - 6.0) / 24.0 * 2 * np.pi)  # a mild daily rhythm
    return {
        "heart_rate_bpm": float(np.clip(p["hr"] + 2.0 * circ + day_shift + p["episode"]["hr"] * stress + rng.normal(0, p["hr_sd"]), 40, 200)),
        "hrv_rmssd_ms": float(np.clip(p["hrv"] - 3.0 * circ + p["episode"]["hrv"] * stress + rng.normal(0, p["hrv_sd"]), 3, 300)),
        "respiration_rate_bpm": float(np.clip(p["resp"] + p["episode"]["resp"] * stress + rng.normal(0, p["resp_sd"]), 4, 40)),
        "skin_temperature_c": float(np.clip(p["temp"] + p["episode"]["temp"] * stress + rng.normal(0, p["temp_sd"]), 25, 40)),
        "eda_microsiemens": float(np.clip(p["eda"] + p["episode"]["eda"] * stress + rng.normal(0, p["eda_sd"]), 0.05, 50)),
    }


def history(seed: int = 1, days: int = 8, per_day: int = 150, spacing_min: int = 5, source: Source = Source.SIMULATED,
            profile: dict | None = None, steps: bool | None = True, quality: float | None = 0.9,
            metrics: tuple[str, ...] = ("hr", "hrv", "resp", "temp", "eda"), start: datetime = START) -> list[Record]:
    """Resting windows, `per_day` per day from 07:00 UTC, `days` days from `start`."""
    rng = np.random.default_rng(seed)
    p = profile or PROFILE
    keys = {"hr": "heart_rate_bpm", "hrv": "hrv_rmssd_ms", "resp": "respiration_rate_bpm", "temp": "skin_temperature_c", "eda": "eda_microsiemens"}
    out: list[Record] = []
    for d in range(days):
        shift = float(rng.normal(0, 1.5))          # a day-to-day difference
        for i in range(per_day):
            at = start + timedelta(days=d, hours=7, minutes=i * spacing_min)
            v = _values(rng, p, 0.0, shift, at.hour + at.minute / 60)
            kw = {keys[m]: v[keys[m]] for m in metrics}
            out.append(Record(recorded_at=at, source=source, window_seconds=60, quality_score=quality,
                              steps=int(rng.integers(0, 3)) if steps else None, **kw))
    return out


def current_window(end: datetime, seed: int = 99, minutes: int = 15, stress: float = 0.0, source: Source = Source.SIMULATED,
                   profile: dict | None = None, steps_per_min: int | None = 1, quality: float | None = 0.9,
                   metrics: tuple[str, ...] = ("hr", "hrv", "resp", "temp", "eda")) -> list[Record]:
    """One record per minute for the last `minutes` minutes before `end`."""
    rng = np.random.default_rng(seed)
    p = profile or PROFILE
    keys = {"hr": "heart_rate_bpm", "hrv": "hrv_rmssd_ms", "resp": "respiration_rate_bpm", "temp": "skin_temperature_c", "eda": "eda_microsiemens"}
    out: list[Record] = []
    for i in range(minutes):
        at = end - timedelta(minutes=minutes - i)
        v = _values(rng, p, stress, 0.0, at.hour + at.minute / 60)
        out.append(Record(recorded_at=at, source=source, window_seconds=60, quality_score=quality,
                          steps=steps_per_min, **{keys[m]: v[keys[m]] for m in metrics}))
    return out


def end_of_history(days: int = 8, per_day: int = 150, spacing_min: int = 5, start: datetime = START) -> datetime:
    return start + timedelta(days=days - 1, hours=7, minutes=per_day * spacing_min) + timedelta(minutes=30)
