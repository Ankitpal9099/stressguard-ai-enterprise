"""Turns the request's records into plain numpy arrays and decides which record may be used for what.

Rules that protect honesty (each one has a test):
- an UNAVAILABLE record is a gap: it is counted, never filled in;
- SIMULATED data is never mixed with MEASURED or USER_ENTERED data in one analysis;
- typed-in (USER_ENTERED) values may inform the current window but never the baseline;
- a record with a low quality score is ignored;
- while the person is moving, heart-rate related signals are confounded, so no estimate is made.
"""
from __future__ import annotations

from dataclasses import dataclass
from datetime import datetime, timezone

import numpy as np

from .config import METRICS, EngineConfig
from .schemas import Record, Source

_FIELD = {
    "HEART_RATE": "heart_rate_bpm",
    "HRV_RMSSD": "hrv_rmssd_ms",
    "RESPIRATION_RATE": "respiration_rate_bpm",
    "SKIN_TEMPERATURE": "skin_temperature_c",
    "EDA": "eda_microsiemens",
}


class MixedSourcesError(ValueError):
    """SIMULATED records were sent together with MEASURED or USER_ENTERED records."""


@dataclass
class Table:
    start: np.ndarray            # seconds since epoch (UTC), start of each window
    end: np.ndarray              # start + window length
    source: np.ndarray           # array of str
    quality: np.ndarray          # nan when not given
    steps_per_min: np.ndarray    # nan when not given
    values: dict[str, np.ndarray]  # metric -> array, nan when not given
    days: np.ndarray             # integer UTC day number (days since epoch)

    def __len__(self) -> int:
        return int(self.start.shape[0])

    def take(self, mask: np.ndarray) -> "Table":
        return Table(self.start[mask], self.end[mask], self.source[mask], self.quality[mask],
                     self.steps_per_min[mask], {m: v[mask] for m, v in self.values.items()}, self.days[mask])


def to_table(records: list[Record]) -> Table:
    n = len(records)
    start = np.empty(n)
    window = np.empty(n)
    source = np.empty(n, dtype=object)
    quality = np.full(n, np.nan)
    steps = np.full(n, np.nan)
    values = {m: np.full(n, np.nan) for m in METRICS}
    for i, r in enumerate(records):
        start[i] = r.recorded_at.astimezone(timezone.utc).timestamp()
        window[i] = r.window_seconds
        source[i] = r.source.value
        if r.quality_score is not None:
            quality[i] = r.quality_score
        if r.steps is not None:
            steps[i] = r.steps * 60.0 / r.window_seconds
        for m in METRICS:
            v = getattr(r, _FIELD[m])
            if v is not None:
                values[m][i] = v
    order = np.argsort(start, kind="stable")
    t = Table(start, start + window, source.astype(str), quality, steps, values, np.floor(start / 86400.0).astype(np.int64))
    return t.take(order)


def check_source_family(records: list[Record]) -> str:
    """Returns "SIMULATED" or "REAL". Raises MixedSourcesError when the two are mixed."""
    kinds = {r.source for r in records}
    simulated = Source.SIMULATED in kinds
    real = bool(kinds & {Source.MEASURED, Source.USER_ENTERED})
    if simulated and real:
        raise MixedSourcesError("SIMULATED records must not be mixed with MEASURED or USER_ENTERED records")
    return "SIMULATED" if simulated else "REAL"


def usable_mask(t: Table, cfg: EngineConfig, *, for_baseline: bool, family: str) -> np.ndarray:
    """Records that may be used. For the baseline only the trusted source of the family counts."""
    if family == "SIMULATED":
        allowed = ("SIMULATED",)
    else:
        allowed = ("MEASURED",) if for_baseline else ("MEASURED", "USER_ENTERED")
    ok = np.isin(t.source, allowed)
    ok &= np.isnan(t.quality) | (t.quality >= cfg.min_quality)
    return ok


def rest_mask(t: Table, cfg: EngineConfig) -> np.ndarray:
    """True where the person is at rest OR where activity is unknown (cannot be checked)."""
    return np.isnan(t.steps_per_min) | (t.steps_per_min <= cfg.rest_max_steps_per_min)


def active_mask(t: Table, cfg: EngineConfig) -> np.ndarray:
    """True only where activity is known and above the resting limit."""
    return ~np.isnan(t.steps_per_min) & (t.steps_per_min > cfg.rest_max_steps_per_min)


def utc_day_label(day_number: int) -> str:
    return datetime.fromtimestamp(int(day_number) * 86400, tz=timezone.utc).strftime("%Y-%m-%d")
