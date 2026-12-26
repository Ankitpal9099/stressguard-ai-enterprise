"""Rule-based wellness suggestions. Generic, gentle, and never containing a measured value (so they can be stored
or shown anywhere). They are suggestions for awareness, not treatment."""
from __future__ import annotations

from .schemas import Recommendation, Trend
from .scoring import CurrentScore

_AROUSAL_DRIVERS = {"HEART_RATE", "EDA", "RESPIRATION_RATE"}


def recommend(score: CurrentScore | None, trend: Trend, activity_known: bool) -> list[Recommendation]:
    if score is None:
        return []
    out: list[Recommendation] = []
    drivers = [m.metric for m in sorted(score.metrics, key=lambda m: m.contribution, reverse=True) if m.contribution > 0.25][:2]
    elevated = score.level in ("MODERATE", "HIGH")

    if elevated and (score.level == "HIGH" or any(d in _AROUSAL_DRIVERS for d in drivers)):
        out.append(Recommendation(
            category="BREATHING", title="Try a few minutes of slow breathing",
            body="Sit comfortably. Breathe in for about four seconds and out for about six, for around five minutes. "
                 "This is a general relaxation exercise, not a treatment."))
    if elevated:
        out.append(Recommendation(
            category="BREAK", title="Take a short break",
            body="Step away from your work or screen for five to ten minutes, ideally somewhere quiet or outside."))
    if elevated and "HRV_RMSSD" in drivers:
        out.append(Recommendation(
            category="SLEEP", title="Look after your sleep tonight",
            body="Tiredness and short sleep often go together with these signals. A regular bedtime and less screen time "
                 "before bed can help. This engine cannot see your sleep."))
    if score.level == "MODERATE" and activity_known:
        out.append(Recommendation(
            category="MOVEMENT", title="A short, easy walk",
            body="Gentle movement for ten minutes can help you reset."))
    if trend.status == "OK" and trend.direction == "RISING" and elevated:
        out.append(Recommendation(
            category="OTHER", title="Your pattern has been rising for several days",
            body="Consider planning a lighter day or talking to someone you trust about what is going on."))
    if score.level == "HIGH":
        out.append(Recommendation(
            category="OTHER", title="If you feel unwell, talk to a professional",
            body="This is a wellness indicator, not a diagnosis. If you feel unwell or distressed, please talk to a "
                 "doctor or another qualified professional."))
    return out[:5]
