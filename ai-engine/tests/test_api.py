"""The HTTP interface: authentication, error format, privacy of values, limits."""
from __future__ import annotations

import logging

import pytest
from fastapi.testclient import TestClient

from stressguard_ai.api import MAX_BODY_BYTES, create_app

import simulation as sim

KEY = "k" * 40
END = sim.end_of_history()


@pytest.fixture()
def client(monkeypatch):
    monkeypatch.setenv("STRESSGUARD_AI_API_KEY", KEY)
    return TestClient(create_app(), raise_server_exceptions=False)


def body(records, **extra):
    return {"records": [r.model_dump(by_alias=True, mode="json") for r in records], **extra}


def good_payload():
    return body(sim.history() + sim.current_window(END, stress=1.0))


def test_health_and_model_card_are_public_and_honest(client):
    h = client.get("/health").json()
    assert h["status"] == "UP" and h["analysis"] == "READY"
    m = client.get("/v1/model").json()
    assert m["clinicallyValidated"] is False and m["metrics"]["accuracy"] == "not measured"
    assert len(m["limitations"]) >= 8


def test_analyze_needs_the_key_and_fails_closed_without_one(client, monkeypatch):
    assert client.post("/v1/analyze", json=good_payload()).status_code == 401
    assert client.post("/v1/analyze", json=good_payload(), headers={"X-Api-Key": "x" * 40}).status_code == 401
    monkeypatch.delenv("STRESSGUARD_AI_API_KEY")
    r = client.post("/v1/analyze", json=good_payload(), headers={"X-Api-Key": KEY})
    assert r.status_code == 503 and r.json()["code"] == "AUTH_NOT_CONFIGURED"
    assert client.get("/health").json()["analysis"] == "NOT_CONFIGURED"
    monkeypatch.setenv("STRESSGUARD_AI_API_KEY", "short")                      # a short key is not accepted either
    assert client.post("/v1/analyze", json=good_payload(), headers={"X-Api-Key": "short"}).status_code == 503


def test_a_good_request_returns_the_documented_shape_in_camel_case(client):
    r = client.post("/v1/analyze", json=good_payload(), headers={"X-Api-Key": KEY})
    assert r.status_code == 200
    j = r.json()
    assert j["status"] == "OK" and j["prediction"]["dataBasis"] == "SIMULATED" and j["prediction"]["level"] == "HIGH"
    for k in ("stressIndex", "confidence", "inputRecordCount", "windowStart", "windowEnd", "explanation"):
        assert k in j["prediction"]
    assert {"metric", "meanValue", "stdDev", "sampleCount", "windowDays", "source"} <= set(j["baselines"][0])
    assert j["model"]["name"] == "personal-baseline-deviation" and "disclaimer" in j
    assert r.headers["cache-control"] == "no-store" and r.headers["x-content-type-options"] == "nosniff"


def test_an_invalid_request_names_the_field_but_never_repeats_the_value(client):
    p = good_payload()
    p["records"][3]["heartRateBpm"] = 987.654
    r = client.post("/v1/analyze", json=p, headers={"X-Api-Key": KEY})
    assert r.status_code == 400 and r.json()["code"] == "VALIDATION_FAILED"
    assert any("heartRateBpm" in e["field"] and "records.3" in e["field"] for e in r.json()["errors"])
    assert "987.654" not in r.text and "987" not in r.text


def test_mixed_sources_are_refused_with_422(client):
    p = good_payload()
    p["records"][-1]["source"] = "MEASURED"
    r = client.post("/v1/analyze", json=p, headers={"X-Api-Key": KEY})
    assert r.status_code == 422 and r.json()["code"] == "MIXED_SOURCES"


def test_not_enough_data_is_a_200_with_a_reason_and_no_number(client):
    p = body(sim.history(days=1, per_day=20) + sim.current_window(sim.end_of_history(days=1, per_day=20)))
    r = client.post("/v1/analyze", json=p, headers={"X-Api-Key": KEY})
    j = r.json()
    assert r.status_code == 200 and j["status"] == "INSUFFICIENT_DATA" and j["prediction"] is None
    assert j["reasons"] and j["recommendations"] == []


def test_request_id_is_kept_when_valid_and_replaced_when_not(client):
    assert client.get("/health", headers={"X-Request-Id": "abc12345-def"}).headers["x-request-id"] == "abc12345-def"
    other = client.get("/health", headers={"X-Request-Id": "bad id\twith space"}).headers["x-request-id"]
    assert other != "bad id\twith space" and len(other) >= 32


def test_errors_use_one_format_everywhere(client):
    r = client.get("/nope")
    j = r.json()
    assert r.status_code == 404 and j["code"] == "HTTP_404" and j["requestId"] and "timestamp" in j
    assert client.post("/health").status_code == 405


def test_a_huge_body_is_refused_before_it_is_read(client):
    r = client.post("/v1/analyze", content=b"x" * (MAX_BODY_BYTES + 10), headers={"X-Api-Key": KEY, "Content-Type": "application/json"})
    assert r.status_code == 413 and r.json()["code"] == "PAYLOAD_TOO_LARGE"


def test_the_log_never_contains_measured_values(client, caplog):
    p = good_payload()
    p["records"][-1]["heartRateBpm"] = 137.25
    with caplog.at_level(logging.DEBUG):
        client.post("/v1/analyze", json=p, headers={"X-Api-Key": KEY})
    text = "\n".join(r.getMessage() for r in caplog.records)
    assert "analyze requestId=" in text and "137.25" not in text and KEY not in text


def test_the_openapi_description_is_published(client):
    spec = client.get("/openapi.json").json()
    assert "/v1/analyze" in spec["paths"] and "/v1/model" in spec["paths"]
    assert "AnalyzeRequest" in spec["components"]["schemas"]
