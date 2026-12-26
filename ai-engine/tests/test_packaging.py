"""The engine is installed in two ways: Vercel reads pyproject.toml, the Docker image reads requirements.txt.
A pin that differs between them would make the live copy different from the tested one."""
from __future__ import annotations

import importlib
import re
import tomllib
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent


def _norm(name: str) -> str:
    return re.sub(r"[-_.]+", "-", name).lower()


def _requirements() -> dict[str, str]:
    pins = {}
    for line in (ROOT / "requirements.txt").read_text(encoding="utf-8").splitlines():
        line = line.split("#")[0].split(";")[0].strip()
        if line:
            name, version = line.split("==")
            pins[_norm(name)] = version
    return pins


def test_every_pin_in_pyproject_is_the_same_pin_in_requirements():
    project = tomllib.loads((ROOT / "pyproject.toml").read_text(encoding="utf-8"))
    req = _requirements()
    deps = project["project"]["dependencies"]
    assert deps, "pyproject.toml must list the dependencies: Vercel ignores requirements.txt when it exists"
    for dep in deps:
        name, version = dep.split("==")             # every dependency must be pinned exactly
        assert req.get(_norm(name)) == version, f"{dep} differs from requirements.txt"


def test_pyproject_does_not_pin_a_package_the_engine_cannot_import_without():
    project = tomllib.loads((ROOT / "pyproject.toml").read_text(encoding="utf-8"))
    names = {_norm(d.split("==")[0]) for d in project["project"]["dependencies"]}
    assert {"numpy", "fastapi", "pydantic"} <= names     # what stressguard_ai imports directly


def test_the_vercel_entrypoint_exists_and_is_the_application():
    project = tomllib.loads((ROOT / "pyproject.toml").read_text(encoding="utf-8"))
    module, attr = project["tool"]["vercel"]["entrypoint"].split(":")
    from fastapi import FastAPI
    assert isinstance(getattr(importlib.import_module(module), attr), FastAPI)
