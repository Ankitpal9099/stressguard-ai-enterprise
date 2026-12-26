"""HTTP interface of the engine (FastAPI).

- The engine is STATELESS: it keeps nothing, reads no database and writes no file. The caller (the backend) sends
  the records it is allowed to send and stores what comes back.
- /v1/analyze needs the header X-Api-Key. The key comes from the environment (STRESSGUARD_AI_API_KEY, at least 32
  characters). Without a key the endpoint refuses (503): it fails closed instead of running open.
- Measured values are never written to the log and never echoed in an error message.
"""
from __future__ import annotations

import hmac
import logging
import os
import re
import uuid
from datetime import datetime, timezone

from fastapi import Depends, FastAPI, Header, Request
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from starlette.exceptions import HTTPException as StarletteHTTPException

from . import __version__
from .config import MODEL_NAME, MODEL_VERSION
from .engine import analyze
from .model_card import MODEL_INFO
from .schemas import AnalyzeRequest, AnalyzeResponse, ModelInfo
from .signals import MixedSourcesError

log = logging.getLogger("stressguard_ai")
MAX_BODY_BYTES = 4_000_000
_REQUEST_ID = re.compile(r"^[A-Za-z0-9-]{8,64}$")


class ApiError(Exception):
    def __init__(self, status: int, code: str, detail: str, title: str):
        self.status, self.code, self.detail, self.title = status, code, detail, title


def _error(request: Request, status: int, code: str, title: str, detail: str, errors: list[dict] | None = None) -> JSONResponse:
    body = {"detail": detail, "status": status, "title": title, "code": code,
            "requestId": getattr(request.state, "request_id", None),
            "timestamp": datetime.now(timezone.utc).isoformat()}
    if errors:
        body["errors"] = errors
    return JSONResponse(body, status_code=status)


def _configured_key() -> str | None:
    key = os.environ.get("STRESSGUARD_AI_API_KEY", "")
    return key if len(key) >= 32 else None


def require_key(x_api_key: str | None = Header(default=None, alias="X-Api-Key")) -> None:
    expected = _configured_key()
    if expected is None:
        raise ApiError(503, "AUTH_NOT_CONFIGURED", "the engine has no API key configured (STRESSGUARD_AI_API_KEY, at least 32 characters)", "Service Unavailable")
    if x_api_key is None or not hmac.compare_digest(x_api_key.encode("utf-8"), expected.encode("utf-8")):
        raise ApiError(401, "UNAUTHORIZED", "missing or wrong API key", "Unauthorized")


def create_app() -> FastAPI:
    app = FastAPI(title="StressGuard AI engine", version=__version__,
                  description="Stateless wellness-indicator engine. Not a medical device. See /v1/model for its limits.")

    @app.middleware("http")
    async def request_id_and_limits(request: Request, call_next):
        incoming = request.headers.get("x-request-id", "")
        request.state.request_id = incoming if _REQUEST_ID.match(incoming) else str(uuid.uuid4())
        length = request.headers.get("content-length")
        if length and length.isdigit() and int(length) > MAX_BODY_BYTES:
            response = _error(request, 413, "PAYLOAD_TOO_LARGE", "Payload Too Large", f"the request body may be at most {MAX_BODY_BYTES} bytes")
        else:
            response = await call_next(request)
        response.headers["X-Request-Id"] = request.state.request_id
        response.headers["Cache-Control"] = "no-store"
        response.headers["X-Content-Type-Options"] = "nosniff"
        return response

    @app.exception_handler(ApiError)
    async def _api_error(request: Request, exc: ApiError):
        return _error(request, exc.status, exc.code, exc.title, exc.detail)

    @app.exception_handler(RequestValidationError)
    async def _validation(request: Request, exc: RequestValidationError):
        # only the field path and the rule, never the submitted value
        errors = [{"field": ".".join(str(p) for p in e["loc"] if p != "body"), "message": e["msg"]} for e in exc.errors()][:50]
        return _error(request, 400, "VALIDATION_FAILED", "Bad Request", "the request is not valid", errors)

    @app.exception_handler(StarletteHTTPException)
    async def _http(request: Request, exc: StarletteHTTPException):
        titles = {404: "Not Found", 405: "Method Not Allowed"}
        return _error(request, exc.status_code, f"HTTP_{exc.status_code}", titles.get(exc.status_code, "Error"), "the request cannot be handled")

    @app.exception_handler(Exception)
    async def _unexpected(request: Request, exc: Exception):
        log.error("unexpected error requestId=%s type=%s", getattr(request.state, "request_id", "-"), type(exc).__name__)
        return _error(request, 500, "INTERNAL_ERROR", "Internal Server Error", "something went wrong; use the requestId when reporting it")

    @app.get("/health")
    def health() -> dict:
        return {"status": "UP", "model": MODEL_NAME, "version": MODEL_VERSION,
                "analysis": "READY" if _configured_key() else "NOT_CONFIGURED"}

    @app.get("/v1/model", response_model=ModelInfo, response_model_by_alias=True)
    def model_card() -> ModelInfo:
        return MODEL_INFO

    @app.post("/v1/analyze", response_model=AnalyzeResponse, response_model_by_alias=True, dependencies=[Depends(require_key)])
    def analyze_endpoint(payload: AnalyzeRequest, request: Request) -> AnalyzeResponse:
        try:
            result = analyze(payload)
        except MixedSourcesError as exc:
            raise ApiError(422, "MIXED_SOURCES", str(exc), "Unprocessable Entity")
        log.info("analyze requestId=%s records=%d status=%s", request.state.request_id, len(payload.records), result.status)
        return result

    return app


app = create_app()
