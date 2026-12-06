"""Shared fixtures: test profile, in-memory stores, a controllable clock."""

from __future__ import annotations

import hashlib
from collections.abc import Iterator
from dataclasses import dataclass
from datetime import UTC, datetime, timedelta
from pathlib import Path
from typing import Any

import pytest
from fastapi.testclient import TestClient

from app.config import Profile, Settings
from app.container import Container, build_memory_container
from app.main import create_app

PNG = b"\x89PNG\r\n\x1a\n" + b"\x00" * 120
JPEG = b"\xff\xd8\xff\xe0" + b"\x01" * 120


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


class FakeClock:
    """Wall clock and monotonic clock that only move when a test says so."""

    def __init__(self) -> None:
        self.wall = datetime(2026, 1, 1, 12, 0, tzinfo=UTC)
        self.mono = 1000.0

    def now(self) -> datetime:
        return self.wall

    def monotonic(self) -> float:
        return self.mono

    def advance(self, seconds: float) -> None:
        self.wall += timedelta(seconds=seconds)
        self.mono += seconds


@dataclass
class DeviceHandle:
    device_id: str
    token: str

    @property
    def headers(self) -> dict[str, str]:
        return {"Authorization": f"Bearer {self.token}"}


@pytest.fixture
def clock() -> FakeClock:
    return FakeClock()


@pytest.fixture
def settings(tmp_path: Path) -> Settings:
    return Settings(
        profile=Profile.TEST,
        blob_local_dir=str(tmp_path / "blobs"),
        max_upload_bytes=4096,
        register_rate_per_ip_per_minute=1000,
        register_rate_global_per_minute=1000,
        transfer_rate_per_device_per_minute=1000,
        ws_auth_timeout_seconds=0.5,
        ws_max_message_bytes=1024,
    )


@pytest.fixture
def container(settings: Settings, clock: FakeClock) -> Container:
    return build_memory_container(settings, now=clock.now, monotonic=clock.monotonic)


@pytest.fixture
def client(settings: Settings, container: Container) -> Iterator[TestClient]:
    app = create_app(settings, container)
    with TestClient(app) as c:
        yield c


@pytest.fixture
def register(client: TestClient) -> Any:
    def _register(name: str = "phone") -> DeviceHandle:
        r = client.post("/api/v1/devices/register", json={"name": name})
        assert r.status_code == 201, r.text
        body = r.json()
        return DeviceHandle(body["device_id"], body["token"])

    return _register


@pytest.fixture
def pair(client: TestClient) -> Any:
    def _pair(a: DeviceHandle, b: DeviceHandle) -> None:
        code = client.post("/api/v1/devices/pairing/code", headers=b.headers).json()["code"]
        r = client.post("/api/v1/devices/pairing/claim", headers=a.headers, json={"code": code})
        assert r.status_code == 200, r.text

    return _pair


@pytest.fixture
def peers(register: Any, pair: Any) -> tuple[DeviceHandle, DeviceHandle, DeviceHandle]:
    """Paired devices A and B plus an unpaired outsider X."""
    a, b, x = register("A"), register("B"), register("X")
    pair(a, b)
    return a, b, x
