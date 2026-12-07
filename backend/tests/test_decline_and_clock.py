"""Receiver declines and clock skew: the server clock alone decides the drop window."""

from __future__ import annotations

from typing import Any

from fastapi.testclient import TestClient

from tests.conftest import PNG, DeviceHandle, FakeClock, sha256

BASE = "/api/v1/transfers"
WINDOW = 8.0
SKEWED = {"Date": "Sat, 01 Jan 2000 00:00:00 GMT"}


def _upload(client: TestClient, a: DeviceHandle, b: DeviceHandle, held: bool) -> str:
    body = {
        "target_device_id": b.device_id,
        "filename": "photo.png",
        "mime_type": "image/png",
        "size_bytes": len(PNG),
        "sha256": sha256(PNG),
        "held": held,
    }
    r = client.post(BASE, headers=a.headers, json=body)
    assert r.status_code == 201, r.text
    tid = str(r.json()["transfer_id"])
    up = client.put(f"{BASE}/{tid}/content", headers=a.headers, content=PNG)
    assert up.status_code == 200, up.text
    return tid


def _state(client: TestClient, who: DeviceHandle, tid: str) -> str:
    return str(client.get(f"{BASE}/{tid}", headers=who.headers).json()["state"])


def test_only_the_receiver_can_decline(client: TestClient, peers: Any) -> None:
    a, b, x = peers
    tid = _upload(client, a, b, held=False)
    assert client.post(f"{BASE}/{tid}/reject", headers=a.headers).status_code == 404
    assert client.post(f"{BASE}/{tid}/reject", headers=x.headers).status_code == 404
    assert _state(client, a, tid) == "offered"


def test_sender_sees_the_decline_and_it_is_final(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid = _upload(client, a, b, held=False)
    r = client.post(f"{BASE}/{tid}/reject", headers=b.headers)
    assert r.status_code == 200, r.text
    assert r.json()["state"] == "rejected"
    assert _state(client, a, tid) == "rejected"
    assert client.post(f"{BASE}/{tid}/reject", headers=b.headers).status_code == 409
    assert client.post(f"{BASE}/{tid}/accept", headers=b.headers).status_code == 409
    assert client.post(f"{BASE}/{tid}/cancel", headers=a.headers).status_code == 409


def test_skewed_client_time_cannot_widen_the_window(client: TestClient, peers: Any, clock: FakeClock) -> None:
    a, b, _ = peers
    tid = _upload(client, a, b, held=True)
    r = client.post(
        f"{BASE}/{tid}/hand-left", headers={**a.headers, **SKEWED}, json={"hand_left_at": "2099-01-01T00:00:00Z"}
    )
    assert r.status_code == 200, r.text
    clock.advance(WINDOW + 0.001)
    late = client.post(f"{BASE}/release", headers={**b.headers, **SKEWED}, json={"released_at": "2099-01-01T00:00:01Z"})
    assert late.status_code == 404
    assert _state(client, a, tid) == "ready"


def test_skewed_client_time_cannot_close_an_open_window(client: TestClient, peers: Any, clock: FakeClock) -> None:
    a, b, _ = peers
    tid = _upload(client, a, b, held=True)
    r = client.post(
        f"{BASE}/{tid}/hand-left", headers={**a.headers, **SKEWED}, json={"hand_left_at": "2000-01-01T00:00:00Z"}
    )
    assert r.status_code == 200, r.text
    clock.advance(WINDOW / 2)
    ok = client.post(f"{BASE}/release", headers={**b.headers, **SKEWED}, json={"released_at": "2000-01-01T00:00:00Z"})
    assert ok.status_code == 200, ok.text
    assert ok.json()["transfer"]["transfer_id"] == tid
