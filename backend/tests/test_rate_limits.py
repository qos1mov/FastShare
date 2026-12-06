"""Rate limits: per-device transfer bucket, registration Retry-After, limiter arithmetic."""

from __future__ import annotations

import asyncio
from pathlib import Path

import pytest
from fastapi.testclient import TestClient

from app.config import Profile, Settings
from app.container import build_memory_container
from app.main import create_app
from app.ratelimit import TokenBucketLimiter
from tests.conftest import FakeClock


def _client(tmp_path: Path, clock: FakeClock, **limits: int) -> TestClient:
    s = Settings(profile=Profile.TEST, blob_local_dir=str(tmp_path), **limits)
    return TestClient(create_app(s, build_memory_container(s, now=clock.now, monotonic=clock.monotonic)))


def _headers(c: TestClient) -> dict[str, str]:
    r = c.post("/api/v1/devices/register", json={"name": "p"})
    assert r.status_code == 201, r.text
    return {"Authorization": f"Bearer {r.json()['token']}"}


def test_transfer_routes_return_429_with_retry_after(tmp_path: Path) -> None:
    clock = FakeClock()
    with _client(tmp_path, clock, transfer_rate_per_device_per_minute=3) as c:
        a = _headers(c)
        codes = [c.get("/api/v1/transfers/nope", headers=a).status_code for _ in range(3)]
        assert codes == [404, 404, 404]
        limited = c.post("/api/v1/transfers/release", headers=a)
        assert limited.status_code == 429
        assert limited.headers["Retry-After"] == "20"
        assert limited.json()["detail"] == "transfer rate limit exceeded"
        clock.advance(20)
        assert c.get("/api/v1/transfers/nope", headers=a).status_code == 404


def test_transfer_limit_is_per_device(tmp_path: Path) -> None:
    clock = FakeClock()
    with _client(tmp_path, clock, transfer_rate_per_device_per_minute=1) as c:
        a = _headers(c)
        b = _headers(c)
        assert c.get("/api/v1/transfers/nope", headers=a).status_code == 404
        assert c.get("/api/v1/transfers/nope", headers=a).status_code == 429
        assert c.get("/api/v1/transfers/nope", headers=b).status_code == 404


def test_unauthenticated_transfer_call_is_401_not_counted(tmp_path: Path) -> None:
    clock = FakeClock()
    with _client(tmp_path, clock, transfer_rate_per_device_per_minute=1) as c:
        for _ in range(3):
            assert c.post("/api/v1/transfers/release").status_code == 401
        a = _headers(c)
        assert c.get("/api/v1/transfers/nope", headers=a).status_code == 404


def test_registration_429_carries_retry_after(tmp_path: Path) -> None:
    clock = FakeClock()
    with _client(tmp_path, clock, register_rate_per_ip_per_minute=3) as c:
        codes = [c.post("/api/v1/devices/register", json={"name": "p"}).status_code for _ in range(3)]
        assert codes == [201, 201, 201]
        r = c.post("/api/v1/devices/register", json={"name": "p"})
        assert r.status_code == 429
        assert r.headers["Retry-After"] == "20"


def test_acquire_returns_whole_seconds_until_a_token() -> None:
    now = [0.0]
    limiter = TokenBucketLimiter(60, lambda: now[0])

    async def run() -> list[int]:
        waits = [await limiter.acquire("k") for _ in range(60)]
        waits.append(await limiter.acquire("k"))
        now[0] = 0.5
        waits.append(await limiter.acquire("k"))
        now[0] = 1.0
        waits.append(await limiter.acquire("k"))
        return waits

    waits = asyncio.run(run())
    assert waits[:60] == [0] * 60
    assert waits[60:] == [1, 1, 0]


def test_allow_matches_acquire() -> None:
    limiter = TokenBucketLimiter(1, lambda: 0.0)

    async def run() -> tuple[bool, bool]:
        return await limiter.allow("k"), await limiter.allow("k")

    assert asyncio.run(run()) == (True, False)


@pytest.mark.parametrize("bad", [0, -1])
def test_limiter_rejects_non_positive_rate(bad: int) -> None:
    with pytest.raises(ValueError):
        TokenBucketLimiter(bad, lambda: 0.0)
