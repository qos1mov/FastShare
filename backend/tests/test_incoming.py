"""Offers reach the receiver: pushed over the WebSocket and listed by GET /transfers/incoming."""

from __future__ import annotations

from typing import Any

from fastapi.testclient import TestClient

from tests.conftest import PNG, DeviceHandle, sha256

INCOMING = "/api/v1/transfers/incoming"


def _offered(client: TestClient, a: DeviceHandle, b: DeviceHandle) -> str:
    body = {
        "target_device_id": b.device_id,
        "filename": "p.png",
        "mime_type": "image/png",
        "size_bytes": len(PNG),
        "sha256": sha256(PNG),
    }
    tid = str(client.post("/api/v1/transfers", headers=a.headers, json=body).json()["transfer_id"])
    r = client.put(f"/api/v1/transfers/{tid}/content", headers=a.headers, content=PNG)
    assert r.json()["state"] == "offered"
    return tid


def _ids(client: TestClient, d: DeviceHandle) -> list[str]:
    r = client.get(INCOMING, headers=d.headers)
    assert r.status_code == 200
    return [str(x["transfer_id"]) for x in r.json()["items"]]


def test_upload_pushes_offer_to_connected_receiver(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    with client.websocket_connect("/api/v1/ws", headers=b.headers) as ws:
        assert ws.receive_json()["type"] == "ready"
        tid = _offered(client, a, b)
        frame = ws.receive_json()
    assert frame["type"] == "transfer_offer"
    assert frame["transfer_id"] == tid
    assert frame["source_device_id"] == a.device_id
    assert frame["size_bytes"] == len(PNG)


def test_incoming_lists_offers_for_the_receiver_only(client: TestClient, peers: Any) -> None:
    a, b, x = peers
    tid = _offered(client, a, b)
    assert _ids(client, b) == [tid]
    assert _ids(client, a) == []
    assert _ids(client, x) == []


def test_accepted_offer_leaves_the_list(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid = _offered(client, a, b)
    assert client.post(f"/api/v1/transfers/{tid}/accept", headers=b.headers).status_code == 200
    assert _ids(client, b) == []


def test_incoming_requires_auth(client: TestClient) -> None:
    assert client.get(INCOMING).status_code == 401


def test_hand_left_tells_the_receiver_a_photo_is_coming(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    body = {
        "target_device_id": b.device_id,
        "filename": "p.png",
        "mime_type": "image/png",
        "size_bytes": len(PNG),
        "sha256": sha256(PNG),
        "held": True,
    }
    tid = str(client.post("/api/v1/transfers", headers=a.headers, json=body).json()["transfer_id"])
    with client.websocket_connect("/api/v1/ws", headers=b.headers) as ws:
        assert ws.receive_json()["type"] == "ready"
        assert client.post(f"/api/v1/transfers/{tid}/hand-left", headers=a.headers).status_code == 200
        frame = ws.receive_json()
    assert frame["type"] == "transfer_incoming"
    assert frame["transfer_id"] == tid
    assert frame["source_device_id"] == a.device_id
    assert frame["window_seconds"] > 0
