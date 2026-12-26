"""A person's own resting baseline: robust centre (median) and robust spread (1.4826 x MAD, with a floor)."""
from __future__ import annotations

from dataclasses import dataclass

import numpy as np

from .config import METRICS, SPREAD_FLOOR_ABS, SPREAD_FLOOR_REL, EngineConfig
from .signals import Table


@dataclass(frozen=True)
class Baseline:
    metric: str
    center: float
    spread: float
    sample_count: int
    days: int            # distinct UTC days that contributed
    window_days: int     # how far back the baseline looks (configuration)


def robust_center_spread(x: np.ndarray, metric: str) -> tuple[float, float]:
    center = float(np.median(x))
    mad = float(np.median(np.abs(x - center)))
    spread = max(1.4826 * mad, SPREAD_FLOOR_ABS[metric], SPREAD_FLOOR_REL * abs(center))
    return center, spread


def compute_baselines(history: Table, cfg: EngineConfig) -> tuple[dict[str, Baseline], dict[str, str]]:
    """`history` must already be filtered (trusted source, good quality, at rest, before the current window).
    Returns (baselines, reasons) where reasons[metric] says why a metric has no baseline."""
    baselines: dict[str, Baseline] = {}
    reasons: dict[str, str] = {}
    for m in METRICS:
        v = history.values[m]
        have = ~np.isnan(v)
        n = int(have.sum())
        if n == 0:
            reasons[m] = "no resting values of this metric in the history"
            continue
        days = int(np.unique(history.days[have]).shape[0])
        if n < cfg.min_baseline_windows:
            reasons[m] = f"only {n} resting values in the history; at least {cfg.min_baseline_windows} are needed"
            continue
        if days < cfg.min_baseline_days:
            reasons[m] = f"values from only {days} day(s); at least {cfg.min_baseline_days} different days are needed"
            continue
        center, spread = robust_center_spread(v[have], m)
        baselines[m] = Baseline(m, center, spread, n, days, cfg.baseline_days)
    return baselines, reasons
