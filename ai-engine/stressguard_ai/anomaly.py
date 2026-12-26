"""Anomaly detection against the person's own resting history. Two checks, both unsupervised:

1. one metric far from the person's usual value (robust z-score above a limit);
2. an unusual COMBINATION of metrics (Mahalanobis distance of the current values, compared with the distances
   of the person's own resting history; the limit is that history's 99.5th percentile).

An anomaly means "unusual for this person at rest". It is not a finding about health: movement, caffeine,
illness, a loose strap and many other harmless things can cause it.
"""
from __future__ import annotations

import numpy as np

from .baseline import Baseline
from .config import DIRECTION, UNITS, EngineConfig
from .schemas import Anomaly
from .scoring import CurrentScore
from .signals import Table

_NAMES = {
    "HEART_RATE": "Heart rate",
    "HRV_RMSSD": "Heart-rate variability",
    "RESPIRATION_RATE": "Breathing rate",
    "SKIN_TEMPERATURE": "Skin temperature",
    "EDA": "Skin conductance",
}


def metric_anomalies(score: CurrentScore, cfg: EngineConfig) -> list[Anomaly]:
    out: list[Anomaly] = []
    for ms in score.metrics:
        if abs(ms.z) >= cfg.anomaly_metric_z:
            direction = "HIGH" if ms.z > 0 else "LOW"
            out.append(Anomaly(
                kind="METRIC", metric=ms.metric, score=round(abs(ms.z), 2), direction=direction,
                message=f"{_NAMES[ms.metric]} is unusually {direction.lower()} compared with your own resting normal "
                        f"({abs(ms.z):.1f} usual spreads away). Many harmless things can cause this."))
    return out


def combination_anomaly(score: CurrentScore, history: Table, baselines: dict[str, Baseline],
                        cfg: EngineConfig) -> tuple[Anomaly | None, str | None]:
    """Returns (anomaly or None, reason why the check was skipped or None)."""
    metrics = [ms.metric for ms in score.metrics]
    if len(metrics) < 2:
        return None, "the combination check needs at least two metrics in the current window"
    cols = []
    for m in metrics:
        b = baselines[m]
        cols.append((history.values[m] - b.center) / b.spread)
    x = np.column_stack(cols)
    rows = ~np.isnan(x).any(axis=1)
    x = x[rows]
    if x.shape[0] < cfg.min_joint_rows:
        return None, f"only {x.shape[0]} resting windows had all of these metrics together; {cfg.min_joint_rows} are needed"
    cov = np.cov(x, rowvar=False)
    cov = np.atleast_2d(cov)
    lam = 0.1                                    # shrink towards the identity: a stable inverse with limited data
    cov = (1 - lam) * cov + lam * np.eye(cov.shape[0])
    inv = np.linalg.inv(cov)
    d2_hist = np.einsum("ij,jk,ik->i", x, inv, x)
    limit = float(np.quantile(d2_hist, cfg.anomaly_quantile))
    cur = np.array([[ms.z for ms in score.metrics]])
    d2 = float(np.einsum("ij,jk,ik->i", cur, inv, cur)[0])
    if limit <= 0 or d2 <= limit:
        return None, None
    return Anomaly(
        kind="COMBINATION", score=round(d2 / limit, 2),
        message="This combination of signals is unusual for you at rest, even if each one alone is not extreme. "
                "Many harmless things can cause this."), None
