"""Authenticated WebSocket signaling: auth, validation, forged offers, sessions."""

from __future__ import annotations

from typing import Any

import pytest
from fastapi.testclient import TestClient
from starlette.websockets import WebSocketDisconnect

from tests.conftest import PNG, DeviceHandle, sha256

WS = "/api/v1/ws"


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


def _closed_with(ws: Any) -> int:
    with pytest.raises(WebSocketDisconnect) as exc:
        ws.receive_json()
    return int(exc.value.code)


def test_header_auth_ready(client: TestClient, register: Any) -> None:
    a = register()
    with client.websocket_connect(WS, headers=a.headers) as ws:
        assert ws.receive_json() == {"type": "ready", "device_id": a.device_id}


def test_first_frame_auth(client: TestClient, register: Any) -> None:
    a = register()
    with client.websocket_connect(WS) as ws:
        ws.send_json({"type": "auth", "token": a.token})
        assert ws.receive_json()["device_id"] == a.device_id


def test_bad_header_token_closes_4401(client: TestClient) -> None:
    with client.websocket_connect(WS, headers={"Authorization": "Bearer nope"}) as ws:
        assert _closed_with(ws) == 4401


def test_bad_first_frame_closes_4401(client: TestClient) -> None:
    with client.websocket_connect(WS) as ws:
        ws.send_text("not json")
        assert _closed_with(ws) == 4401


def test_auth_timeout_closes_4401(client: TestClient) -> None:
    with client.websocket_connect(WS) as ws:
        assert _closed_with(ws) == 4401


def test_revoked_token_closes_4401(client: TestClient, register: Any) -> None:
    a = register()
    client.post("/api/v1/devices/me/revoke", headers=a.headers)
    with client.websocket_connect(WS, headers=a.headers) as ws:
        assert _closed_with(ws) == 4401


@pytest.mark.parametrize("frame", ["{not json", '{"type": "nope"}', '{"type": "transfer_offer"}', "[]"])
def test_invalid_messages_are_rejected(client: TestClient, register: Any, frame: str) -> None:
    a = register()
    with client.websocket_connect(WS, headers=a.headers) as ws:
        ws.receive_json()
        ws.send_text(frame)
        assert ws.receive_json() == {"type": "error", "code": "invalid_message"}
        ws.send_json({"type": "ping"})
        assert ws.receive_json() == {"type": "pong"}


def test_oversize_frame_closes_1009(client: TestClient, register: Any) -> None:
    a = register()
    with client.websocket_connect(WS, headers=a.headers) as ws:
        ws.receive_json()
        ws.send_text('{"type": "ping", "pad": "' + "x" * 2048 + '"}')
        assert _closed_with(ws) == 1009


def test_forged_offer_is_refused(client: TestClient, register: Any, pair: Any) -> None:
    a, b, x = register("A"), register("B"), register("X")
    pair(a, b)
    tid = _offered(client, a, b)
    with client.websocket_connect(WS, headers=x.headers) as ws:
        ws.receive_json()
        ws.send_json({"type": "transfer_offer", "transfer_id": tid})
        assert ws.receive_json() == {"type": "error", "code": "offer_refused"}
        ws.send_json({"type": "transfer_offer", "transfer_id": "does-not-exist"})
        assert ws.receive_json() == {"type": "error", "code": "offer_refused"}


def test_receiver_cannot_offer(client: TestClient, register: Any, pair: Any) -> None:
    a, b = register("A"), register("B")
    pair(a, b)
    tid = _offered(client, a, b)
    with client.websocket_connect(WS, headers=b.headers) as ws:
        ws.receive_json()
        ws.send_json({"type": "transfer_offer", "transfer_id": tid})
        assert ws.receive_json()["code"] == "offer_refused"


def test_offer_source_comes_from_session(client: TestClient, register: Any, pair: Any) -> None:
    a, b, x = register("A"), register("B"), register("X")
    pair(a, b)
    tid = _offered(client, a, b)
    with client.websocket_connect(WS, headers=b.headers) as wb, client.websocket_connect(WS, headers=a.headers) as wa:
        wb.receive_json()
        wa.receive_json()
        # A claims to be X; the server ignores the field and uses the session.
        wa.send_json({"type": "transfer_offer", "transfer_id": tid, "source_device_id": x.device_id})
        assert wa.receive_json() == {"type": "offer_sent", "transfer_id": tid, "delivered": True}
        offer = wb.receive_json()
        assert offer["type"] == "transfer_offer"
        assert offer["transfer_id"] == tid
        assert offer["source_device_id"] == a.device_id
        assert offer["size_bytes"] == len(PNG)


def test_offer_to_offline_receiver_not_delivered(client: TestClient, register: Any, pair: Any) -> None:
    a, b = register("A"), register("B")
    pair(a, b)
    tid = _offered(client, a, b)
    with client.websocket_connect(WS, headers=a.headers) as wa:
        wa.receive_json()
        wa.send_json({"type": "transfer_offer", "transfer_id": tid})
        assert wa.receive_json()["delivered"] is False


def test_duplicate_session_newest_wins(client: TestClient, register: Any) -> None:
    a = register()
    with client.websocket_connect(WS, headers=a.headers) as old:
        old.receive_json()
        with client.websocket_connect(WS, headers=a.headers) as new:
            assert new.receive_json()["type"] == "ready"
            assert _closed_with(old) == 4409
            new.send_json({"type": "ping"})
            assert new.receive_json() == {"type": "pong"}


def test_ws_marks_device_online(client: TestClient, register: Any, pair: Any) -> None:
    a, b = register("A"), register("B")
    pair(a, b)
    with client.websocket_connect(WS, headers=b.headers) as wb:
        wb.receive_json()
        assert client.get("/api/v1/devices", headers=a.headers).json()[0]["online"] is True
