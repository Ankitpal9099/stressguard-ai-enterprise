"""StressGuard AI engine: a stateless service that turns a person's wellness summaries into a personal,
explained, honestly labelled wellness indicator. It is not a medical device and makes no diagnosis."""
from .config import MODEL_NAME, MODEL_VERSION

__version__ = MODEL_VERSION
__all__ = ["MODEL_NAME", "MODEL_VERSION", "__version__"]
