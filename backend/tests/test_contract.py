"""API contract fixtures shared with the Android app.

Every v1 response shape is recorded in shared/contract/<name>.json with random
values (ids, tokens, grants, pairing codes) replaced by fixed placeholders.
The test fails when a response no longer matches the committed fixture, unless
FASTSHARE_UPDATE_CONTRACT=1 is set, which rewrites the fixtures.
"""

from __future__ import annotations

import json
import os
import re
from pathlib import Path
from typing import Any

import pytest
from fastapi.testclient import TestClient

from tests.conftest import PNG, sha256

CONTRACT_DIR = Path(__file__).resolve().parents[2] / "shared" / "contract"
_UUID = re.compile(r"^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$")
_OPAQUE_KEYS = {"token": "<token>", "grant": "<grant>", "code": "<pairing-code>"}


def _normalize(value: Any, key: str | None = None, ids: dict[str, str] | None = None) -> Any:
    ids = {} if ids is None else ids
    if isinstance(value, dict):
        return {k: _normalize(v, k, ids) for k, v in value.items()}
    if isinstance(value, list):
        return [_normalize(v, key, ids) for v in value]
    if isinstance(value, str):
        if key in _OPAQUE_KEYS and not (key == "code" and value.islower()):
            return _OPAQUE_KEYS[key]
        if _UUID.match(value):
            return ids.setdefault(value, f"<id-{len(ids) + 1}>")
    return value


def _check(name: str, payload: Any, ids: dict[str, str]) -> None:
    normalized = _normalize(payload, ids=ids)
    text = json.dumps(normalized, indent=2, sort_keys=True) + "\n"
    path = CONTRACT_DIR / f"{name}.json"
    if os.environ.get("FASTSHARE_UPDATE_CONTRACT") == "1" or not path.exists():
        CONTRACT_DIR.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")
        return
    assert path.read_text(encoding="utf-8") == text, (
        f"{name} contract changed; rerun with FASTSHARE_UPDATE_CONTRACT=1 and update the Android models"
    )


def test_contract_fixtures(client: TestClient) -> None:
    ids: dict[str, str] = {}
    reg_a = client.post("/api/v1/devices/register", json={"name": "Sender", "app_version": "1.0.0"})
    reg_b = client.post("/api/v1/devices/register", json={"name": "Receiver", "app_version": "1.0.0"})
    _check("device_register", reg_a.json(), ids)
    a, b = reg_a.json(), reg_b.json()
    ha = {"Authorization": f"Bearer {a['token']}"}
    hb = {"Authorization": f"Bearer {b['token']}"}

    _check("device_heartbeat", client.post("/api/v1/devices/me/heartbeat", headers=hb).json(), ids)
    code = client.post("/api/v1/devices/pairing/code", headers=hb)
    assert code.status_code == 201
    _check("pairing_code", code.json(), ids)
    claim = client.post("/api/v1/devices/pairing/claim", headers=ha, json={"code": code.json()["code"]})
    _check("pairing_claim", claim.json(), ids)
    _check("device_list", client.get("/api/v1/devices", headers=ha).json(), ids)

    body = {
        "target_device_id": b["device_id"],
        "filename": "photo.png",
        "mime_type": "image/png",
        "size_bytes": len(PNG),
        "sha256": sha256(PNG),
    }
    created = client.post("/api/v1/transfers", headers={**ha, "Idempotency-Key": "contract-1"}, json=body)
    assert created.status_code == 201
    _check("transfer_create", created.json(), ids)
    tid = created.json()["transfer_id"]

    with (
        client.websocket_connect("/api/v1/ws", headers=hb) as wb,
        client.websocket_connect("/api/v1/ws", headers=ha) as wa,
    ):
        _check("ws_ready", wb.receive_json(), ids)
        wa.receive_json()
        uploaded = client.put(f"/api/v1/transfers/{tid}/content", headers=ha, content=PNG)
        _check("transfer_upload", uploaded.json(), ids)
        wa.send_json({"type": "transfer_offer", "transfer_id": tid})
        _check("ws_offer_sent", wa.receive_json(), ids)
        _check("ws_transfer_offer", wb.receive_json(), ids)
        wa.send_json({"type": "ping"})
        _check("ws_pong", wa.receive_json(), ids)
        wa.send_text("{bad")
        _check("ws_error", wa.receive_json(), ids)

    _check("transfer_get", client.get(f"/api/v1/transfers/{tid}", headers=hb).json(), ids)
    accepted = client.post(f"/api/v1/transfers/{tid}/accept", headers=hb)
    _check("transfer_accept", accepted.json(), ids)
    dl = client.get(f"/api/v1/transfers/{tid}/content", headers={**hb, "X-Download-Grant": accepted.json()["grant"]})
    assert dl.status_code == 200
    done = client.post(f"/api/v1/transfers/{tid}/complete", headers=hb, json={"sha256": sha256(PNG)})
    _check("transfer_complete", done.json(), ids)

    _check("error_not_found", client.get("/api/v1/transfers/missing", headers=hb).json(), ids)
    _check("error_unauthorized", client.get("/api/v1/devices").json(), ids)
    _check("app_version", client.get("/api/v1/app/version").json(), ids)
    rotated = client.post("/api/v1/devices/me/rotate", headers=ha)
    _check("device_rotate", rotated.json(), ids)


def test_release_contract_fixtures(client: TestClient, register: Any, pair: Any) -> None:
    ids: dict[str, str] = {}
    a, b = register("Sender"), register("Receiver")
    pair(a, b)
    body = {
        "target_device_id": b.device_id,
        "filename": "photo.png",
        "mime_type": "image/png",
        "size_bytes": len(PNG),
        "sha256": sha256(PNG),
        "held": True,
    }
    created = client.post("/api/v1/transfers", headers=a.headers, json=body)
    assert created.status_code == 201, created.text
    tid = created.json()["transfer_id"]
    uploaded = client.put(f"/api/v1/transfers/{tid}/content", headers=a.headers, content=PNG)
    assert uploaded.json()["state"] == "ready"
    left = client.post(f"/api/v1/transfers/{tid}/hand-left", headers=a.headers)
    assert left.status_code == 200, left.text
    _check("transfer_hand_left", left.json(), ids)
    released = client.post("/api/v1/transfers/release", headers=b.headers)
    assert released.status_code == 200, released.text
    _check("transfer_release", released.json(), ids)


@pytest.mark.parametrize(
    "name", ["device_register", "transfer_create", "ws_transfer_offer", "app_version", "transfer_release"]
)
def test_fixtures_hold_no_secrets(name: str) -> None:
    text = (CONTRACT_DIR / f"{name}.json").read_text(encoding="utf-8")
    # The SHA-256 of the public test image is expected content, not a secret.
    text = text.replace(sha256(PNG), "<sha256-of-test-png>")
    assert not re.search(r"[A-Za-z0-9_-]{40,}", text), "a raw token leaked into a contract fixture"
