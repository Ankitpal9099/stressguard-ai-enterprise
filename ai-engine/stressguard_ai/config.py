"""Every number that shapes a result lives here, in one place, so it can be read, reviewed and changed on purpose.

None of these numbers was fitted to data. They are design decisions (see docs/MODEL_CARD.md). Changing one
means a new model version.
"""
from __future__ import annotations

from dataclasses import dataclass

MODEL_NAME = "personal-baseline-deviation"
MODEL_VERSION = "1.0.0"
MODEL_ALGORITHM = "ROBUST_Z_WEIGHTED"  # fits varchar(32) of model_versions.algorithm

# The five metrics the database can hold a baseline for (user_baselines_metric_chk).
METRICS = ("HEART_RATE", "HRV_RMSSD", "RESPIRATION_RATE", "SKIN_TEMPERATURE", "EDA")

# +1: a value HIGHER than usual points towards arousal; -1: a value LOWER than usual does.
DIRECTION = {"HEART_RATE": 1, "HRV_RMSSD": -1, "RESPIRATION_RATE": 1, "SKIN_TEMPERATURE": -1, "EDA": 1}

# Prior weights. They reflect the direction and rough relative usefulness reported for these signals in the
# literature. They are NOT fitted and NOT validated. They are renormalised over the metrics that are present.
WEIGHT = {"HRV_RMSSD": 0.30, "HEART_RATE": 0.25, "EDA": 0.20, "RESPIRATION_RATE": 0.15, "SKIN_TEMPERATURE": 0.10}

# Smallest spread that is believed, so a very steady signal cannot turn a tiny change into a huge z-score.
SPREAD_FLOOR_ABS = {"HEART_RATE": 2.0, "HRV_RMSSD": 4.0, "RESPIRATION_RATE": 0.7, "SKIN_TEMPERATURE": 0.25, "EDA": 0.15}
SPREAD_FLOOR_REL = 0.03  # also at least 3 % of the centre value

UNITS = {"HEART_RATE": "bpm", "HRV_RMSSD": "ms", "RESPIRATION_RATE": "breaths/min", "SKIN_TEMPERATURE": "C", "EDA": "microsiemens"}


@dataclass(frozen=True)
class EngineConfig:
    # --- baseline
    baseline_days: int = 28            # look back this far before the current window
    min_baseline_windows: int = 100    # per metric, resting windows; below this: no estimate at all
    target_baseline_windows: int = 300  # confidence reaches its maximum here
    min_baseline_days: int = 3         # distinct UTC days; below this: no estimate at all
    target_baseline_days: int = 7
    # --- data quality and context
    min_quality: float = 0.5           # records below this quality score are ignored
    rest_max_steps_per_min: float = 5.0  # above this the person is moving: heart-rate signals are confounded
    # --- current window
    window_minutes: int = 15
    min_current_records: int = 3
    min_values_per_metric: int = 2
    target_current_records: int = 10
    # --- stress index
    z_clip: float = 4.0
    index_midpoint: float = 1.0        # combined deviation at which the index is 50
    index_slope: float = 1.5
    level_moderate: float = 33.0
    level_high: float = 66.0
    # --- anomalies
    anomaly_metric_z: float = 3.5
    anomaly_quantile: float = 0.995
    min_joint_rows: int = 100
    # --- trend
    trend_min_days: int = 7
    trend_min_windows_per_day: int = 20
    trend_max_span_days: int = 10      # the last 7 observed days must lie within this many calendar days
    trend_slope_threshold: float = 1.0  # index points per day
    holt_alpha: float = 0.5
    holt_beta: float = 0.3
    holt_phi: float = 0.9
    forecast_z80: float = 1.2816       # 80 % interval


DEFAULT_CONFIG = EngineConfig()
