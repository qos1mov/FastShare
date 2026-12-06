"""docs/API.md must list exactly the operations in /openapi.json, and say how many there are."""

from __future__ import annotations

import re
from pathlib import Path

from fastapi.testclient import TestClient

API_MD = Path(__file__).resolve().parents[2] / "docs" / "API.md"
_METHODS = {"get", "post", "put", "patch", "delete", "head", "options"}
_ROW = re.compile(r"^\|\s*(GET|POST|PUT|PATCH|DELETE|HEAD|OPTIONS)\s*\|\s*`([^`]+)`\s*\|")
_COUNT = re.compile(r"\((\d+) operations\)")


def _documented() -> list[str]:
    rows = []
    for line in API_MD.read_text(encoding="utf-8").splitlines():
        m = _ROW.match(line)
        if m:
            rows.append(f"{m.group(1)} {m.group(2)}")
    return rows


def _served(client: TestClient) -> set[str]:
    spec = client.get("/openapi.json").json()
    return {f"{method.upper()} {path}" for path, ops in spec["paths"].items() for method in ops if method in _METHODS}


def test_api_md_lists_every_openapi_operation(client: TestClient) -> None:
    documented = _documented()
    assert len(documented) == len(set(documented)), "duplicate rows in docs/API.md"
    served = _served(client)
    assert sorted(served - set(documented)) == [], "served but not documented"
    assert sorted(set(documented) - served) == [], "documented but not served"


def test_api_md_states_the_operation_count(client: TestClient) -> None:
    m = _COUNT.search(API_MD.read_text(encoding="utf-8"))
    assert m is not None, "docs/API.md must state '(N operations)'"
    assert int(m.group(1)) == len(_served(client))


def test_api_md_documents_rate_limits() -> None:
    text = API_MD.read_text(encoding="utf-8")
    for needle in ("429", "Retry-After", "FASTSHARE_TRANSFER_RATE_PER_DEVICE_PER_MINUTE"):
        assert needle in text, needle
