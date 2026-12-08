"""Hand Mode preloads: fan-out, first claim wins, discard, boomerang, TTL purge."""

from __future__ import annotations

import asyncio
import uuid
from typing import Any

import pytest
from fastapi.testclient import TestClient

from app.cleanup import purge_preloads
from app.container import Container
from tests.conftest import DeviceHandle, FakeClock

BASE = "/api/v1/preloads"
WS = "/api/v1/ws"
KEY_PATH = "/api/v1/devices/me/public-key"
WRAP = {"b": "wrappedForB_" + "b" * 24, "c": "wrappedForC_" + "c" * 24}


@pytest.fixture
def team(client: TestClient, register: Any, pair: Any) -> dict[str, DeviceHandle]:
    a, b, c, x = register("A"), register("B"), register("C"), register("X")
    pair(a, b)
    pair(a, c)
    for i, d in enumerate((a, b, c, x)):
        r = client.put(KEY_PATH, headers=d.headers, json={"public_key": f"pk{i}" + "k" * 40})
        assert r.status_code == 204, r.text
    return {"a": a, "b": b, "c": c, "x": x}


def _create(client: TestClient, t: dict[str, DeviceHandle], ids: tuple[str, ...] = ("b", "c")) -> str:
    body = {
        "preload_id": uuid.uuid4().hex,
        "mime_type": "image/jpeg",
        "preview_size": 4,
        "full_size": 6,
        "wrapped_keys": {t[k].device_id: WRAP[k] for k in ids},
    }
    r = client.post(BASE, headers=t["a"].headers, json=body)
    assert r.status_code == 201, r.text
    return str(r.json()["preload_id"])


def test_offer_reaches_every_recipient(client: TestClient, team: dict[str, DeviceHandle]) -> None:
    with client.websocket_connect(WS, headers=team["b"].headers) as wb:
        wb.receive_json()
        pid = _create(client, team)
        offer = wb.receive_json()
    assert offer["type"] == "preload_offer"
    assert offer["preload_id"] == pid
    assert offer["source_device_id"] == team["a"].device_id
    assert "wrapped_key" not in offer and "wrapped_keys" not in offer


def test_unpaired_or_keyless_recipient_refused(
    client: TestClient, team: dict[str, DeviceHandle], register: Any, pair: Any
) -> None:
    a = team["a"]
    body = {"preload_id": uuid.uuid4().hex, "mime_type": "image/jpeg", "preview_size": 4, "full_size": 6}
    r = client.post(BASE, headers=a.headers, json={**body, "wrapped_keys": {team["x"].device_id: WRAP["b"]}})
    assert r.status_code == 404
    nokey = register("N")
    pair(a, nokey)
    r = client.post(BASE, headers=a.headers, json={**body, "wrapped_keys": {nokey.device_id: WRAP["b"]}})
    assert r.status_code == 409
    assert client.post(BASE, json={**body, "wrapped_keys": {}}).status_code == 401


def test_first_claim_wins_and_others_discard(client: TestClient, team: dict[str, DeviceHandle]) -> None:
    b, c = team["b"], team["c"]
    with client.websocket_connect(WS, headers=c.headers) as wc:
        wc.receive_json()
        pid = _create(client, team)
        assert wc.receive_json()["type"] == "preload_offer"
        won = client.post(f"{BASE}/{pid}/claim", headers=b.headers)
        assert won.status_code == 200
        assert won.json()["wrapped_key"] == WRAP["b"]
        assert wc.receive_json() == {"type": "preload_discard", "preload_id": pid, "reason": "claimed"}
    assert client.post(f"{BASE}/{pid}/claim", headers=c.headers).status_code == 409
    # A retried claim by the winner gets the same key; outsiders see 404.
    assert client.post(f"{BASE}/{pid}/claim", headers=b.headers).json()["wrapped_key"] == WRAP["b"]
    assert client.post(f"{BASE}/{pid}/claim", headers=team["x"].headers).status_code == 404


def test_server_forgets_losing_keys_and_never_holds_plain_key(
    client: TestClient, container: Container, team: dict[str, DeviceHandle]
) -> None:
    pid = _create(client, team)
    stored = asyncio.run(container.preloads.get(pid))
    assert stored is not None and set(stored.wrapped_keys.values()) == {WRAP["b"], WRAP["c"]}
    client.post(f"{BASE}/{pid}/claim", headers=team["b"].headers)
    stored = asyncio.run(container.preloads.get(pid))
    assert stored is not None and stored.wrapped_keys == {team["b"].device_id: WRAP["b"]}


def test_parts_stream_to_recipients_only(client: TestClient, team: dict[str, DeviceHandle]) -> None:
    pid = _create(client, team)
    a, b, x = team["a"], team["b"], team["x"]
    assert client.put(f"{BASE}/{pid}/parts/preview", headers=b.headers, content=b"abcd").status_code == 404
    assert client.put(f"{BASE}/{pid}/parts/preview", headers=a.headers, content=b"abcd").status_code == 204
    assert client.put(f"{BASE}/{pid}/parts/preview", headers=a.headers, content=b"abcd").status_code == 409
    assert client.put(f"{BASE}/{pid}/parts/full", headers=a.headers, content=b"short").status_code == 422
    assert client.get(f"{BASE}/{pid}/parts/preview", headers=b.headers).content == b"abcd"
    assert client.get(f"{BASE}/{pid}/parts/preview", headers=x.headers).status_code == 404


def test_discard_by_source_tells_everyone(client: TestClient, team: dict[str, DeviceHandle]) -> None:
    pid = _create(client, team)
    with client.websocket_connect(WS, headers=team["b"].headers) as wb:
        wb.receive_json()
        assert client.post(f"{BASE}/{pid}/discard", headers=team["b"].headers).status_code == 404
        assert client.post(f"{BASE}/{pid}/discard", headers=team["a"].headers).status_code == 204
        assert wb.receive_json() == {"type": "preload_discard", "preload_id": pid, "reason": "released"}
    assert client.post(f"{BASE}/{pid}/claim", headers=team["b"].headers).status_code == 409
    assert client.get(f"{BASE}/{pid}/parts/preview", headers=team["b"].headers).status_code == 410


def test_failed_result_sends_boomerang_to_source(client: TestClient, team: dict[str, DeviceHandle]) -> None:
    pid = _create(client, team)
    b = team["b"]
    assert client.post(f"{BASE}/{pid}/result", headers=b.headers, json={"saved": False}).status_code == 404
    client.post(f"{BASE}/{pid}/claim", headers=b.headers)
    with client.websocket_connect(WS, headers=team["a"].headers) as wa:
        wa.receive_json()
        assert client.post(f"{BASE}/{pid}/result", headers=b.headers, json={"saved": False}).status_code == 204
        assert wa.receive_json() == {"type": "preload_failed", "preload_id": pid, "device_id": b.device_id}
    assert client.post(f"{BASE}/{pid}/result", headers=b.headers, json={"saved": True}).status_code == 409


def test_ttl_purge_forgets_preload(
    client: TestClient, container: Container, clock: FakeClock, team: dict[str, DeviceHandle]
) -> None:
    pid = _create(client, team)
    client.put(f"{BASE}/{pid}/parts/preview", headers=team["a"].headers, content=b"abcd")
    assert container.relay.used_bytes == 4
    assert asyncio.run(purge_preloads(container)) == 0
    clock.advance(61)
    assert client.post(f"{BASE}/{pid}/claim", headers=team["b"].headers).status_code == 404
    assert asyncio.run(purge_preloads(container)) == 1
    assert container.relay.used_bytes == 0
    assert asyncio.run(container.preloads.get(pid)) is None


def test_source_chosen_id_is_validated_and_never_reused(client: TestClient, team: dict[str, DeviceHandle]) -> None:
    pid = _create(client, team)
    body = {
        "preload_id": pid,
        "mime_type": "image/jpeg",
        "preview_size": 4,
        "full_size": 6,
        "wrapped_keys": {team["b"].device_id: WRAP["b"]},
    }
    r = client.post(BASE, headers=team["a"].headers, json=body)
    assert r.status_code == 409, r.text
    for bad in ("NOT-HEX", pid.upper(), pid[:31], "../" + pid[:29]):
        r = client.post(BASE, headers=team["a"].headers, json={**body, "preload_id": bad})
        assert r.status_code == 422, (bad, r.text)


def test_claim_after_discard_is_refused(client: TestClient, team: dict[str, DeviceHandle]) -> None:
    pid = _create(client, team)
    assert client.post(f"{BASE}/{pid}/discard", headers=team["a"].headers).status_code == 204
    r = client.post(f"{BASE}/{pid}/claim", headers=team["b"].headers)
    assert r.status_code == 409, r.text


def test_claim_after_ttl_before_purge_is_refused(
    client: TestClient, team: dict[str, DeviceHandle], clock: FakeClock
) -> None:
    pid = _create(client, team)
    clock.advance(3600)
    r = client.post(f"{BASE}/{pid}/claim", headers=team["b"].headers)
    assert r.status_code == 404, r.text


def test_claim_that_expires_while_waiting_for_the_lock_is_refused(
    client: TestClient,
    team: dict[str, DeviceHandle],
    clock: FakeClock,
    container: Container,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    pid = _create(client, team)
    real_update = container.preloads.update

    async def update_after_a_wait(preload_id: str, mutate: Any) -> Any:
        clock.advance(3600)
        return await real_update(preload_id, mutate)

    monkeypatch.setattr(container.preloads, "update", update_after_a_wait)
    r = client.post(f"{BASE}/{pid}/claim", headers=team["b"].headers)
    assert r.status_code == 409, r.text
