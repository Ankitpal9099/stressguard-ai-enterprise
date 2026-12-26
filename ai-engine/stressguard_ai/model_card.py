"""The model card: what this model is for, what it was built from, and what it cannot do. It is returned by the
API (GET /v1/model and inside every answer) so nobody can use a result without the limits."""
from __future__ import annotations

from .config import MODEL_ALGORITHM, MODEL_NAME, MODEL_VERSION
from .schemas import ModelInfo

DISCLAIMER = (
    "This is a wellness indicator relative to your own usual resting state. It is not a medical device, not a "
    "diagnosis and has not been validated on people. If you feel unwell or distressed, please talk to a doctor "
    "or another qualified professional."
)

LIMITATIONS = [
    "Not a medical device. No diagnosis, no clinical validation, no use for employment, insurance or disciplinary decisions.",
    "Nothing is learned from data: the weights and thresholds are fixed design decisions that have not been fitted or validated. Its accuracy on real people has NOT been measured.",
    "The score is relative to the person's own resting baseline. A person who is often stressed at rest gets a baseline that hides it, and the first days have no estimate at all.",
    "Movement raises heart rate and skin conductance without stress. When step counts are missing, movement cannot be checked and the confidence is lowered.",
    "Sleep, caffeine, illness, medication, and what the person reports about their own stress are not used (the data model does not hold them yet).",
    "Wrist and chest sensors differ with fit, skin and temperature. Only a simple quality filter is applied.",
    "The confidence value is data sufficiency and agreement between signals (0 to 1). It is NOT the probability that the estimate is right.",
    "The daily trend and the one-day forecast are plain extrapolation of the person's own past and can be wrong, especially after a change of routine.",
    "Results from SIMULATED data are labelled SIMULATED and only prove that the software works.",
]

MODEL_INFO = ModelInfo(
    name=MODEL_NAME,
    version=MODEL_VERSION,
    algorithm=MODEL_ALGORITHM,
    intended_use="Show a person how far their current resting signals are from their own usual resting state, "
                 "with an explanation, for personal wellness awareness.",
    training_data="None. Fixed formula (robust z-scores against the person's own baseline, weighted, logistic map). "
                  "Nothing was fitted to any dataset.",
    metrics={"accuracy": "not measured", "note": "no labelled data of real people has been used or collected"},
    limitations=LIMITATIONS,
    clinically_validated=False,
    validation_reference=None,
)
