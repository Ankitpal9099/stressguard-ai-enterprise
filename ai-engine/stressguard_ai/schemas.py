"""The contract of the engine. Field names are camelCase and match the backend's biometric API, so records can
be passed through unchanged. Ranges are the same as the backend's (see API_DOCUMENTATION.md)."""
from __future__ import annotations

from datetime import datetime
from enum import Enum
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field, field_validator, model_validator
from pydantic.alias_generators import to_camel

MAX_RECORDS = 20000


class Source(str, Enum):
    MEASURED = "MEASURED"          # a real device measured it
    USER_ENTERED = "USER_ENTERED"  # the person typed it in
    SIMULATED = "SIMULATED"        # demo data from a simulator
    UNAVAILABLE = "UNAVAILABLE"    # a gap, recorded as a gap


class CamelModel(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True, extra="forbid")


class Record(CamelModel):
    """One summary window of one person."""
    recorded_at: datetime
    source: Source
    window_seconds: int = Field(default=60, ge=1, le=3600)
    heart_rate_bpm: float | None = Field(default=None, ge=20, le=250)
    hrv_rmssd_ms: float | None = Field(default=None, ge=0, le=500)
    respiration_rate_bpm: float | None = Field(default=None, ge=2, le=80)
    skin_temperature_c: float | None = Field(default=None, ge=20, le=45)
    eda_microsiemens: float | None = Field(default=None, ge=0, le=200)
    steps: int | None = Field(default=None, ge=0, le=20000)
    quality_score: float | None = Field(default=None, ge=0, le=1)
    # The backend's rows carry these three fields. They are accepted so that a row can be passed through unchanged,
    # and they are NEVER used by the engine (not for the score, not in the answer, not in the log).
    id: str | None = Field(default=None, max_length=64)
    device_id: str | None = Field(default=None, max_length=64)
    received_at: datetime | None = None

    @field_validator("recorded_at")
    @classmethod
    def _must_have_zone(cls, v: datetime) -> datetime:
        if v.tzinfo is None or v.utcoffset() is None:
            raise ValueError("recordedAt needs a time zone (for example 2026-12-25T10:00:00Z)")
        return v

    @model_validator(mode="after")
    def _gap_has_no_values(self) -> "Record":
        has_value = any(
            x is not None
            for x in (self.heart_rate_bpm, self.hrv_rmssd_ms, self.respiration_rate_bpm,
                      self.skin_temperature_c, self.eda_microsiemens, self.steps))
        if self.source == Source.UNAVAILABLE and (has_value or self.quality_score is not None):
            raise ValueError("an UNAVAILABLE record is a gap and must not carry values")
        return self


class AnalyzeRequest(CamelModel):
    records: list[Record] = Field(min_length=1, max_length=MAX_RECORDS)
    window_minutes: int = Field(default=15, ge=5, le=120)
    as_of: datetime | None = None

    @field_validator("as_of")
    @classmethod
    def _as_of_zone(cls, v: datetime | None) -> datetime | None:
        if v is not None and (v.tzinfo is None or v.utcoffset() is None):
            raise ValueError("asOf needs a time zone")
        return v


# ----------------------------------------------------------------------------- response
Level = Literal["LOW", "MODERATE", "HIGH"]
DataBasis = Literal["MEASURED", "USER_ENTERED", "SIMULATED", "MIXED"]


class Reason(CamelModel):
    code: str
    message: str


class ModelInfo(CamelModel):
    name: str
    version: str
    algorithm: str
    intended_use: str
    training_data: str
    metrics: dict[str, object]
    limitations: list[str]
    clinically_validated: bool
    validation_reference: str | None = None


class MetricExplanation(CamelModel):
    metric: str
    unit: str
    current_value: float
    baseline_center: float
    baseline_spread: float
    deviation_z: float = Field(description="how far from the person's own usual value, in robust standard deviations (raw sign)")
    stress_direction_z: float = Field(description="the same, signed so that positive means towards arousal")
    weight: float
    contribution: float = Field(description="share of the combined deviation, in the same units as combinedDeviation")
    index_effect: float = Field(description="how many index points this metric adds compared with it being at the usual value")


class Explanation(CamelModel):
    method: str
    combined_deviation: float
    metrics: list[MetricExplanation]
    ignored_metrics: list[Reason]
    notes: list[str]


class Prediction(CamelModel):
    stress_index: float = Field(description="0 to 100. A wellness indicator relative to the person's own baseline, NOT a medical measurement")
    level: Level
    confidence: float = Field(description="0 to 1: how sufficient and consistent the data is. NOT the probability that the estimate is right")
    data_basis: DataBasis
    input_record_count: int
    window_start: datetime
    window_end: datetime
    explanation: Explanation


class BaselineOut(CamelModel):
    metric: str
    mean_value: float = Field(description="the robust centre (median) of the person's resting values")
    std_dev: float = Field(description="the robust spread (1.4826 x MAD, with a floor)")
    sample_count: int
    window_days: int
    source: Literal["MEASURED", "SIMULATED"]


class Anomaly(CamelModel):
    kind: Literal["METRIC", "COMBINATION"]
    metric: str | None = None
    score: float
    direction: Literal["HIGH", "LOW"] | None = None
    message: str


class TrendPoint(CamelModel):
    day: str
    stress_index: float


class Forecast(CamelModel):
    day: str
    stress_index: float
    low: float
    high: float
    interval: str


class Trend(CamelModel):
    status: Literal["OK", "INSUFFICIENT_DATA"]
    direction: Literal["RISING", "FALLING", "STABLE"] | None = None
    slope_per_day: float | None = None
    points: list[TrendPoint] = []
    forecast: Forecast | None = None
    reasons: list[Reason] = []


class Recommendation(CamelModel):
    category: Literal["BREATHING", "BREAK", "MOVEMENT", "SLEEP", "HYDRATION", "SOCIAL", "OTHER"]
    title: str
    body: str
    origin: Literal["RULE_BASED"] = "RULE_BASED"


class DataQuality(CamelModel):
    records_received: int
    records_in_window: int
    records_used_in_window: int
    gaps_in_window: int
    ignored_low_quality: int
    activity_known: bool
    baseline_records_used: int


class AnalyzeResponse(CamelModel):
    status: Literal["OK", "INSUFFICIENT_DATA"]
    reasons: list[Reason]
    model: ModelInfo
    prediction: Prediction | None
    baselines: list[BaselineOut]
    anomalies: list[Anomaly]
    trend: Trend
    recommendations: list[Recommendation]
    data_quality: DataQuality
    disclaimer: str
