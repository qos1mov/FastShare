"""Paired cross-device drop: held transfers and release-gesture correlation."""

from __future__ import annotations

import asyncio
from typing import Any

import httpx
import pytest
from fastapi.testclient import TestClient

from tests.conftest import PNG, DeviceHandle, FakeClock, sha256

BASE = "/api/v1/transfers"
WINDOW = 8.0


@pytest.fixture
def peers(register: Any, pair: Any) -> tuple[DeviceHandle, DeviceHandle, DeviceHandle]:
    a, b, x = register("A"), register("B"), register("X")
    pair(a, b)
    return a, b, x


def _held(client: TestClient, a: DeviceHandle, b: DeviceHandle, held: bool = True) -> str:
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


def _hand_left(client: TestClient, a: DeviceHandle, tid: str) -> None:
    r = client.post(f"{BASE}/{tid}/hand-left", headers=a.headers)
    assert r.status_code == 200, r.text


def test_held_upload_waits_at_ready(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid = _held(client, a, b)
    assert _state(client, a, tid) == "ready"


def test_hand_left_only_by_source(client: TestClient, peers: Any) -> None:
    a, b, x = peers
    tid = _held(client, a, b)
    assert client.post(f"{BASE}/{tid}/hand-left", headers=b.headers).status_code == 404
    assert client.post(f"{BASE}/{tid}/hand-left", headers=x.headers).status_code == 404


def test_hand_left_refused_for_normal_transfer(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid = _held(client, a, b, held=False)
    assert client.post(f"{BASE}/{tid}/hand-left", headers=a.headers).status_code == 404


def test_release_inside_window_accepts_and_grants(client: TestClient, peers: Any, clock: FakeClock) -> None:
    a, b, _ = peers
    tid = _held(client, a, b)
    _hand_left(client, a, tid)
    clock.advance(3)
    r = client.post(f"{BASE}/release", headers=b.headers)
    assert r.status_code == 200, r.text
    body = r.json()
    assert body["transfer"]["transfer_id"] == tid
    assert body["transfer"]["state"] == "accepted"
    got = client.get(f"{BASE}/{tid}/content", headers={**b.headers, "X-Download-Grant": body["grant"]})
    assert got.status_code == 200
    assert got.content == PNG
    replay = client.get(f"{BASE}/{tid}/content", headers={**b.headers, "X-Download-Grant": body["grant"]})
    assert replay.status_code in (403, 409)


def test_release_exactly_at_window_edge(client: TestClient, peers: Any, clock: FakeClock) -> None:
    a, b, _ = peers
    tid = _held(client, a, b)
    _hand_left(client, a, tid)
    clock.advance(WINDOW)
    assert client.post(f"{BASE}/release", headers=b.headers).status_code == 200


def test_release_just_outside_window(client: TestClient, peers: Any, clock: FakeClock) -> None:
    a, b, _ = peers
    tid = _held(client, a, b)
    _hand_left(client, a, tid)
    clock.advance(WINDOW + 0.001)
    assert client.post(f"{BASE}/release", headers=b.headers).status_code == 404
    assert _state(client, a, tid) == "ready"


def test_release_without_hand_left_matches_nothing(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid = _held(client, a, b)
    assert client.post(f"{BASE}/release", headers=b.headers).status_code == 404
    assert _state(client, a, tid) == "ready"


def test_wrong_receiver_cannot_claim(client: TestClient, peers: Any) -> None:
    a, b, x = peers
    tid = _held(client, a, b)
    _hand_left(client, a, tid)
    assert client.post(f"{BASE}/release", headers=x.headers).status_code == 404
    assert client.post(f"{BASE}/release", headers=a.headers).status_code == 404
    assert _state(client, a, tid) == "ready"


def test_release_requires_auth(client: TestClient, peers: Any) -> None:
    assert client.post(f"{BASE}/release").status_code == 401


def test_duplicate_release_is_refused(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid = _held(client, a, b)
    _hand_left(client, a, tid)
    assert client.post(f"{BASE}/release", headers=b.headers).status_code == 200
    assert client.post(f"{BASE}/release", headers=b.headers).status_code == 404


def test_normal_transfer_is_never_claimed_by_release(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid = _held(client, a, b, held=False)
    assert _state(client, a, tid) == "offered"
    assert client.post(f"{BASE}/release", headers=b.headers).status_code == 404


def test_release_picks_newest_hand_left(client: TestClient, peers: Any, clock: FakeClock) -> None:
    a, b, _ = peers
    first = _held(client, a, b)
    second = _held(client, a, b)
    _hand_left(client, a, first)
    clock.advance(1)
    _hand_left(client, a, second)
    r = client.post(f"{BASE}/release", headers=b.headers)
    assert r.json()["transfer"]["transfer_id"] == second
    assert _state(client, a, first) == "ready"


def test_hand_left_after_accept_is_refused(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid = _held(client, a, b)
    _hand_left(client, a, tid)
    assert client.post(f"{BASE}/release", headers=b.headers).status_code == 200
    assert client.post(f"{BASE}/{tid}/hand-left", headers=a.headers).status_code == 409


async def test_concurrent_releases_have_one_winner(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid = _held(client, a, b)
    _hand_left(client, a, tid)
    transport = httpx.ASGITransport(app=client.app)
    async with httpx.AsyncClient(transport=transport, base_url="http://test") as ac:
        results = await asyncio.gather(*[ac.post(f"{BASE}/release", headers=b.headers) for _ in range(5)])
    codes = sorted(r.status_code for r in results)
    assert codes == [200, 404, 404, 404, 404]
    assert _state(client, a, tid) == "accepted"


def test_release_replay_is_refused(client: TestClient, peers: Any, clock: FakeClock) -> None:
    """Replaying an identical release after a successful claim never yields a second grant,
    and a consumed hand-left cannot be re-armed for another claim."""
    a, b, _ = peers
    tid = _held(client, a, b)
    _hand_left(client, a, tid)
    first = client.post(f"{BASE}/release", headers=b.headers)
    assert first.status_code == 200, first.text
    assert first.json()["transfer"]["transfer_id"] == tid
    grant = first.json()["grant"]
    for _ in range(3):
        clock.advance(1)
        replay = client.post(f"{BASE}/release", headers=b.headers)
        assert replay.status_code == 404
        assert "grant" not in replay.text or grant not in replay.text
    rearm = client.post(f"{BASE}/{tid}/hand-left", headers=a.headers)
    assert rearm.status_code == 409
    assert client.post(f"{BASE}/release", headers=b.headers).status_code == 404
    assert _state(client, a, tid) == "accepted"


def _create_held(client: TestClient, a: DeviceHandle, b: DeviceHandle) -> str:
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
    return str(r.json()["transfer_id"])


def test_window_opens_when_a_slow_upload_finishes(client: TestClient, peers: Any, clock: FakeClock) -> None:
    """The hand left while the photo was still uploading (audit B-6): the window starts when it is ready."""
    a, b, _ = peers
    tid = _create_held(client, a, b)
    _hand_left(client, a, tid)
    assert client.post(f"{BASE}/release", headers=b.headers).status_code == 404
    clock.advance(WINDOW + 5)
    up = client.put(f"{BASE}/{tid}/content", headers=a.headers, content=PNG)
    assert up.status_code == 200, up.text
    clock.advance(1)
    r = client.post(f"{BASE}/release", headers=b.headers)
    assert r.status_code == 200, r.text
    assert r.json()["transfer"]["transfer_id"] == tid


def test_window_after_a_slow_upload_still_closes(client: TestClient, peers: Any, clock: FakeClock) -> None:
    a, b, _ = peers
    tid = _create_held(client, a, b)
    _hand_left(client, a, tid)
    clock.advance(WINDOW + 5)
    up = client.put(f"{BASE}/{tid}/content", headers=a.headers, content=PNG)
    assert up.status_code == 200, up.text
    clock.advance(WINDOW + 0.001)
    assert client.post(f"{BASE}/release", headers=b.headers).status_code == 404
    assert _state(client, a, tid) == "ready"
