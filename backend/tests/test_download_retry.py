"""Download retry after an interrupted stream (audit B-7)."""

from __future__ import annotations

from typing import Any

import pytest
from fastapi.testclient import TestClient

from tests.conftest import PNG, DeviceHandle, sha256

BASE = "/api/v1/transfers"


@pytest.fixture
def peers(register: Any, pair: Any) -> tuple[DeviceHandle, DeviceHandle, DeviceHandle]:
    a, b, x = register("A"), register("B"), register("X")
    pair(a, b)
    return a, b, x


def _offered(client: TestClient, a: DeviceHandle, b: DeviceHandle) -> str:
    body = {
        "target_device_id": b.device_id,
        "filename": "photo.png",
        "mime_type": "image/png",
        "size_bytes": len(PNG),
        "sha256": sha256(PNG),
    }
    r = client.post(BASE, headers=a.headers, json=body)
    assert r.status_code == 201, r.text
    tid = str(r.json()["transfer_id"])
    assert client.put(f"{BASE}/{tid}/content", headers=a.headers, content=PNG).status_code == 200
    return tid


def _interrupted(client: TestClient, a: DeviceHandle, b: DeviceHandle) -> tuple[str, str]:
    """Accept and start a download that never completes: the grant is spent, the state is downloading."""
    tid = _offered(client, a, b)
    grant = client.post(f"{BASE}/{tid}/accept", headers=b.headers).json()["grant"]
    assert client.get(f"{BASE}/{tid}/content", headers={**b.headers, "X-Download-Grant": grant}).status_code == 200
    assert client.get(f"{BASE}/{tid}", headers=b.headers).json()["state"] == "downloading"
    return tid, grant


def test_receiver_gets_a_new_grant_after_an_interrupted_download(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid, old = _interrupted(client, a, b)
    r = client.post(f"{BASE}/{tid}/accept", headers=b.headers)
    assert r.status_code == 200, r.text
    new = r.json()["grant"]
    assert new != old
    got = client.get(f"{BASE}/{tid}/content", headers={**b.headers, "X-Download-Grant": new})
    assert got.status_code == 200
    assert got.content == PNG
    done = client.post(f"{BASE}/{tid}/complete", headers=b.headers, json={"sha256": sha256(PNG)})
    assert done.status_code == 200, done.text
    assert done.json()["state"] == "completed"


def test_spent_grant_stays_refused_after_retry(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid, old = _interrupted(client, a, b)
    assert client.post(f"{BASE}/{tid}/accept", headers=b.headers).status_code == 200
    replay = client.get(f"{BASE}/{tid}/content", headers={**b.headers, "X-Download-Grant": old})
    assert replay.status_code == 403


def test_only_the_receiver_can_get_a_retry_grant(client: TestClient, peers: Any) -> None:
    a, b, x = peers
    tid, _ = _interrupted(client, a, b)
    assert client.post(f"{BASE}/{tid}/accept", headers=x.headers).status_code == 404
    assert client.post(f"{BASE}/{tid}/accept", headers=a.headers).status_code == 404


def test_no_grant_after_completion(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid, _ = _interrupted(client, a, b)
    assert client.post(f"{BASE}/{tid}/complete", headers=b.headers, json={"sha256": sha256(PNG)}).status_code == 200
    assert client.post(f"{BASE}/{tid}/accept", headers=b.headers).status_code == 409
