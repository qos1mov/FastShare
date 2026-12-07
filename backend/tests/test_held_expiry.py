"""A held transfer whose sender died is expired by cleanup and can no longer be claimed."""

from __future__ import annotations

import asyncio
import os
from typing import Any

from fastapi.testclient import TestClient

from app.cleanup import cleanup_once
from app.container import Container
from app.domain.transfer_state import TransferState
from tests.conftest import PNG, DeviceHandle, FakeClock, sha256

BASE = "/api/v1/transfers"


def _held(client: TestClient, a: DeviceHandle, b: DeviceHandle) -> str:
    body = {
        "target_device_id": b.device_id,
        "filename": "photo.png",
        "mime_type": "image/png",
        "size_bytes": len(PNG),
        "sha256": sha256(PNG),
        "held": True,
    }
    r = client.post(BASE, headers=a.headers, json=body)
    assert r.status_code == 201, r.text
    tid = str(r.json()["transfer_id"])
    up = client.put(f"{BASE}/{tid}/content", headers=a.headers, content=PNG)
    assert up.status_code == 200, up.text
    return tid


def _blob_count(container: Container) -> int:
    root = container.settings.blob_local_dir
    return len(os.listdir(root)) if os.path.isdir(root) else 0


def test_abandoned_held_transfer_expires_and_its_blob_is_deleted(
    client: TestClient, peers: Any, clock: FakeClock, container: Container
) -> None:
    a, b, _ = peers
    tid = _held(client, a, b)
    assert _blob_count(container) == 1
    clock.advance(container.settings.transfer_ttl_seconds + 1)
    assert asyncio.run(cleanup_once(container)) == 1
    final = asyncio.run(container.transfers.get(tid))
    assert final is not None
    assert final.state is TransferState.EXPIRED
    assert final.blob_key is None
    assert _blob_count(container) == 0


def test_abandoned_window_cannot_be_claimed_after_expiry(
    client: TestClient, peers: Any, clock: FakeClock, container: Container
) -> None:
    a, b, _ = peers
    tid = _held(client, a, b)
    assert client.post(f"{BASE}/{tid}/hand-left", headers=a.headers).status_code == 200
    clock.advance(container.settings.transfer_ttl_seconds + 1)
    asyncio.run(cleanup_once(container))
    assert client.post(f"{BASE}/release", headers=b.headers).status_code == 404
    assert client.post(f"{BASE}/{tid}/accept", headers=b.headers).status_code == 409


def test_held_transfer_inside_its_ttl_is_kept(
    client: TestClient, peers: Any, clock: FakeClock, container: Container
) -> None:
    a, b, _ = peers
    tid = _held(client, a, b)
    clock.advance(container.settings.transfer_ttl_seconds - 1)
    assert asyncio.run(cleanup_once(container)) == 0
    kept = asyncio.run(container.transfers.get(tid))
    assert kept is not None and kept.state is TransferState.READY
    assert _blob_count(container) == 1
