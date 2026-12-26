"""The transparent scoring model.

    z_m      = (value_m - baseline_centre_m) / baseline_spread_m          (per metric, clipped to +-4)
    s_m      = DIRECTION_m * z_m                                          (positive = towards arousal)
    S        = sum(w_m * s_m) / sum(w_m)                                  (over the metrics that are present)
    index    = 100 / (1 + exp(-slope * (S - midpoint)))                   (0 to 100)

Nothing is learned. The weights, the slope and the midpoint are design decisions (config.py) and are NOT
validated. The index says "how far from your own usual resting state, in the direction that stress usually
moves these signals". It is not a measurement of stress.
"""
from __future__ import annotations

import math
from dataclasses import dataclass

import numpy as np

from .baseline import Baseline
from .config import DIRECTION, METRICS, UNITS, WEIGHT, EngineConfig
from .signals import Table


def index_from_deviation(s: np.ndarray | float, cfg: EngineConfig) -> np.ndarray | float:
    return 100.0 / (1.0 + np.exp(-cfg.index_slope * (np.asarray(s, dtype=float) - cfg.index_midpoint)))


def level_from_index(index: float, cfg: EngineConfig) -> str:
    if index >= cfg.level_high:
        return "HIGH"
    if index >= cfg.level_moderate:
        return "MODERATE"
    return "LOW"


def directed_z(values: np.ndarray, b: Baseline, metric: str, cfg: EngineConfig) -> tuple[np.ndarray, np.ndarray]:
    """Returns (raw z, stress-direction z), both clipped to +-z_clip. nan stays nan."""
    z = np.clip((values - b.center) / b.spread, -cfg.z_clip, cfg.z_clip)
    return z, z * DIRECTION[metric]


def per_window_deviation(t: Table, baselines: dict[str, Baseline], cfg: EngineConfig) -> tuple[np.ndarray, np.ndarray]:
    """Combined deviation S for every window of `t`, and the weight share of the metrics that were present.
    Windows without any usable metric get nan."""
    n = len(t)
    num = np.zeros(n)
    den = np.zeros(n)
    total = sum(WEIGHT[m] for m in baselines) if baselines else 0.0
    for m, b in baselines.items():
        _, s = directed_z(t.values[m], b, m, cfg)
        ok = ~np.isnan(s)
        num[ok] += WEIGHT[m] * s[ok]
        den[ok] += WEIGHT[m]
    with np.errstate(invalid="ignore", divide="ignore"):
        dev = np.where(den > 0, num / den, np.nan)
    coverage = den / sum(WEIGHT.values()) if total > 0 else np.zeros(n)
    return dev, coverage


@dataclass(frozen=True)
class MetricScore:
    metric: str
    unit: str
    value: float
    center: float
    spread: float
    z: float
    z_dir: float
    weight: float        # renormalised over the metrics used
    contribution: float  # weight * z_dir, in units of S
    index_effect: float


@dataclass(frozen=True)
class CurrentScore:
    combined_deviation: float
    index: float
    level: str
    metrics: list[MetricScore]
    ignored: dict[str, str]          # metric -> reason
    weight_coverage: float           # share of the total prior weight that was present (0 to 1)


def score_current(current: Table, baselines: dict[str, Baseline], cfg: EngineConfig) -> CurrentScore | None:
    """`current` holds the usable records of the current window. Returns None when no metric can be scored."""
    used: list[tuple[str, float, Baseline]] = []
    ignored: dict[str, str] = {}
    for m in METRICS:
        v = current.values[m]
        have = v[~np.isnan(v)]
        if have.size == 0:
            ignored[m] = "not reported in the current window"
        elif m not in baselines:
            ignored[m] = "no usable personal baseline yet"
        elif have.size < cfg.min_values_per_metric:
            ignored[m] = f"only {have.size} value in the current window; at least {cfg.min_values_per_metric} are needed"
        else:
            used.append((m, float(np.median(have)), baselines[m]))
    if not used:
        return None

    total_w = sum(WEIGHT[m] for m, _, _ in used)
    parts: list[tuple[str, float, Baseline, float, float, float]] = []
    s_sum = 0.0
    for m, val, b in used:
        z = float(np.clip((val - b.center) / b.spread, -cfg.z_clip, cfg.z_clip))
        zd = z * DIRECTION[m]
        w = WEIGHT[m] / total_w
        s_sum += w * zd
        parts.append((m, val, b, z, zd, w))
    index = float(index_from_deviation(s_sum, cfg))

    scores: list[MetricScore] = []
    for m, val, b, z, zd, w in parts:
        s_without = s_sum - w * zd                      # this metric at its usual value (z = 0), weights unchanged
        effect = index - float(index_from_deviation(s_without, cfg))
        scores.append(MetricScore(m, UNITS[m], val, b.center, b.spread, z, zd, w, w * zd, effect))
    coverage = total_w / sum(WEIGHT.values())
    return CurrentScore(s_sum, index, level_from_index(index, cfg), scores, ignored, coverage)


def agreement(z_dir_values: list[float]) -> float:
    """1 when the metrics point the same way and by a similar amount, lower when they disagree. One metric: 0.7."""
    if len(z_dir_values) < 2:
        return 0.7
    sd = float(np.std(z_dir_values))
    return 0.5 + 0.5 * (1.0 - min(1.0, sd / 3.0))


def round2(x: float) -> float:
    return float(round(x, 2)) if math.isfinite(x) else 0.0
