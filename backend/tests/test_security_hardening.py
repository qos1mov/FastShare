"""Security hardening: pairing-claim rate limit and HTTP security headers."""

from __future__ import annotations

from pathlib import Path

from fastapi.testclient import TestClient

from app.config import Profile, Settings
from app.container import build_memory_container
from app.main import create_app
from tests.conftest import FakeClock

CLAIM = "/api/v1/devices/pairing/claim"


def _client(tmp_path: Path, clock: FakeClock, **limits: int) -> TestClient:
    s = Settings(profile=Profile.TEST, blob_local_dir=str(tmp_path), **limits)
    return TestClient(create_app(s, build_memory_container(s, now=clock.now, monotonic=clock.monotonic)))


def _headers(c: TestClient) -> dict[str, str]:
    r = c.post("/api/v1/devices/register", json={"name": "p"})
    assert r.status_code == 201, r.text
    return {"Authorization": f"Bearer {r.json()['token']}"}


def test_pairing_claim_is_rate_limited_per_device(tmp_path: Path) -> None:
    clock = FakeClock()
    with _client(tmp_path, clock, pairing_claim_rate_per_device_per_minute=3) as c:
        a = _headers(c)
        b = _headers(c)
        code = c.post("/api/v1/devices/pairing/code", headers=b).json()["code"]
        wrong = "Z" * len(code) if code != "Z" * len(code) else "Y" * len(code)
        guesses = [c.post(CLAIM, headers=a, json={"code": wrong}).status_code for _ in range(3)]
        assert guesses == [404, 404, 404]
        limited = c.post(CLAIM, headers=a, json={"code": wrong})
        assert limited.status_code == 429
        assert limited.headers["Retry-After"] == "20"
        assert limited.json()["detail"] == "pairing rate limit exceeded"
        # While limited even the right code is refused and stays unconsumed.
        assert c.post(CLAIM, headers=a, json={"code": code}).status_code == 429
        # The bucket is per device: another phone still gets a normal answer.
        assert c.post(CLAIM, headers=b, json={"code": wrong}).status_code == 404
        clock.advance(20)
        ok = c.post(CLAIM, headers=a, json={"code": code})
        assert ok.status_code == 200, ok.text


def test_unauthenticated_claim_is_401_not_counted(tmp_path: Path) -> None:
    clock = FakeClock()
    with _client(tmp_path, clock, pairing_claim_rate_per_device_per_minute=1) as c:
        for _ in range(3):
            assert c.post(CLAIM, json={"code": "ZZZZZZZZ"}).status_code == 401
        a = _headers(c)
        assert c.post(CLAIM, headers=a, json={"code": "ZZZZZZZZ"}).status_code != 429


def test_security_headers_on_every_http_response(tmp_path: Path) -> None:
    clock = FakeClock()
    with _client(tmp_path, clock) as c:
        responses = [
            c.get("/healthz"),
            c.post("/api/v1/devices/register", json={"name": "p"}),
            c.get("/api/v1/transfers/nope"),
        ]
        assert [r.status_code for r in responses] == [200, 201, 401]
        for r in responses:
            assert r.headers["X-Content-Type-Options"] == "nosniff"
            assert r.headers["Cache-Control"] == "no-store"
            assert r.headers["Referrer-Policy"] == "no-referrer"
