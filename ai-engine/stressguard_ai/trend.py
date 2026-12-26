"""Daily trend and a one-day-ahead forecast of the index.

Per day: the median of the combined deviation over that day's resting windows (needs enough windows), turned into
the index. Forecast: damped Holt linear smoothing with an 80 % interval from the one-step-ahead errors of the
series itself. This is statistical extrapolation of the person's own past. It says nothing about causes and can be
wrong, especially after a change in routine.
"""
from __future__ import annotations

import numpy as np

from .baseline import Baseline
from .config import EngineConfig
from .schemas import Forecast, Reason, Trend, TrendPoint
from .scoring import index_from_deviation, per_window_deviation
from .signals import Table, utc_day_label


def holt_damped(y: np.ndarray, alpha: float, beta: float, phi: float) -> tuple[float, np.ndarray]:
    """Returns (one-step-ahead forecast, array of one-step-ahead errors)."""
    level = float(y[0])
    trend = float(y[1] - y[0])
    errors = []
    for t in range(1, len(y)):
        pred = level + phi * trend
        errors.append(float(y[t]) - pred)
        new_level = alpha * float(y[t]) + (1 - alpha) * (level + phi * trend)
        trend = beta * (new_level - level) + (1 - beta) * phi * trend
        level = new_level
    return level + phi * trend, np.array(errors)


def theil_sen_slope(y: np.ndarray) -> float:
    n = len(y)
    slopes = [(y[j] - y[i]) / (j - i) for i in range(n) for j in range(i + 1, n)]
    return float(np.median(slopes))


def compute_trend(history: Table, baselines: dict[str, Baseline], cfg: EngineConfig) -> Trend:
    if not baselines:
        return Trend(status="INSUFFICIENT_DATA", reasons=[Reason(code="NO_BASELINE", message="no personal baseline yet")])
    dev, _ = per_window_deviation(history, baselines, cfg)
    ok = ~np.isnan(dev)
    days = history.days[ok]
    dev = dev[ok]
    labels: list[int] = []
    daily: list[float] = []
    for d in np.unique(days):
        sel = days == d
        if int(sel.sum()) >= cfg.trend_min_windows_per_day:
            labels.append(int(d))
            daily.append(float(index_from_deviation(float(np.median(dev[sel])), cfg)))
    if len(labels) < cfg.trend_min_days:
        return Trend(status="INSUFFICIENT_DATA", reasons=[Reason(
            code="TREND_TOO_FEW_DAYS",
            message=f"{len(labels)} day(s) with at least {cfg.trend_min_windows_per_day} resting windows; "
                    f"{cfg.trend_min_days} are needed")])
    last = labels[-14:]
    y = np.array(daily[-14:])
    recent = last[-cfg.trend_min_days:]
    if recent[-1] - recent[0] > cfg.trend_max_span_days:
        return Trend(status="INSUFFICIENT_DATA", reasons=[Reason(
            code="TREND_GAPS", message="the last days with data are too far apart to describe a trend")])
    points = [TrendPoint(day=utc_day_label(d), stress_index=round(float(v), 1)) for d, v in zip(last, y)]
    slope = theil_sen_slope(y[-cfg.trend_min_days:])
    direction = "RISING" if slope >= cfg.trend_slope_threshold else "FALLING" if slope <= -cfg.trend_slope_threshold else "STABLE"
    fc, err = holt_damped(y, cfg.holt_alpha, cfg.holt_beta, cfg.holt_phi)
    sd = float(np.std(err, ddof=1)) if len(err) >= 3 else 0.0
    half = cfg.forecast_z80 * sd
    forecast = Forecast(
        day=utc_day_label(last[-1] + 1),
        stress_index=round(float(np.clip(fc, 0, 100)), 1),
        low=round(float(np.clip(fc - half, 0, 100)), 1),
        high=round(float(np.clip(fc + half, 0, 100)), 1),
        interval="80 % interval from the errors of this person's own past forecasts")
    return Trend(status="OK", direction=direction, slope_per_day=round(slope, 2), points=points, forecast=forecast)
