"""Transfer lifecycle, authorization and upload integrity."""

from __future__ import annotations

import asyncio
import os
import uuid
from typing import Any

import pytest
from fastapi.testclient import TestClient

from app.cleanup import cleanup_once
from app.container import Container
from app.domain.transfer_state import IllegalTransition, TransferState, transition
from app.storage.base import Transfer
from tests.conftest import JPEG, PNG, DeviceHandle, FakeClock, sha256

BASE = "/api/v1/transfers"


@pytest.fixture
def peers(register: Any, pair: Any) -> tuple[DeviceHandle, DeviceHandle, DeviceHandle]:
    a, b, x = register("A"), register("B"), register("X")
    pair(a, b)
    return a, b, x


def _body(target: str, data: bytes = PNG, **kw: Any) -> dict[str, Any]:
    return {
        "target_device_id": target,
        "filename": "photo.png",
        "mime_type": "image/png",
        "size_bytes": len(data),
        "sha256": sha256(data),
        **kw,
    }


def _create(client: TestClient, a: DeviceHandle, b: DeviceHandle, data: bytes = PNG, **kw: Any) -> str:
    r = client.post(BASE, headers=a.headers, json=_body(b.device_id, data, **kw))
    assert r.status_code == 201, r.text
    return str(r.json()["transfer_id"])


def _offered(client: TestClient, a: DeviceHandle, b: DeviceHandle) -> str:
    tid = _create(client, a, b)
    r = client.put(f"{BASE}/{tid}/content", headers=a.headers, content=PNG)
    assert r.status_code == 200, r.text
    assert r.json()["state"] == "offered"
    return tid


def _state(client: TestClient, who: DeviceHandle, tid: str) -> str:
    return str(client.get(f"{BASE}/{tid}", headers=who.headers).json()["state"])


def _blob_count(container: Container) -> int:
    root = container.settings.blob_local_dir
    return len([f for f in os.listdir(root)]) if os.path.isdir(root) else 0


def test_full_lifecycle(client: TestClient, peers: Any, container: Container) -> None:
    a, b, _ = peers
    tid = _offered(client, a, b)
    grant = client.post(f"{BASE}/{tid}/accept", headers=b.headers).json()["grant"]
    r = client.get(f"{BASE}/{tid}/content", headers={**b.headers, "X-Download-Grant": grant})
    assert r.status_code == 200
    assert r.content == PNG
    assert r.headers["X-Content-SHA256"] == sha256(PNG)
    assert r.headers["Cache-Control"] == "no-store"
    done = client.post(f"{BASE}/{tid}/complete", headers=b.headers, json={"sha256": sha256(PNG)})
    assert done.json()["state"] == "completed"
    assert _blob_count(container) == 0


def test_target_is_required(client: TestClient, peers: Any) -> None:
    a, _, _ = peers
    body = _body("x")
    del body["target_device_id"]
    assert client.post(BASE, headers=a.headers, json=body).status_code == 422


def test_unpaired_and_unknown_target_look_the_same(client: TestClient, peers: Any) -> None:
    a, _, x = peers
    r1 = client.post(BASE, headers=a.headers, json=_body(x.device_id))
    r2 = client.post(BASE, headers=a.headers, json=_body(str(uuid.uuid4())))
    assert r1.status_code == r2.status_code == 404
    assert r1.json() == r2.json()


def test_cannot_send_to_self(client: TestClient, peers: Any) -> None:
    a, _, _ = peers
    assert client.post(BASE, headers=a.headers, json=_body(a.device_id)).status_code == 400


def test_create_requires_auth(client: TestClient, peers: Any) -> None:
    _, b, _ = peers
    assert client.post(BASE, json=_body(b.device_id)).status_code == 401


@pytest.mark.parametrize("name", ["../../etc/passwd", "..\\..\\win.ini", "/abs/path.png", "a\x00b.png"])
def test_path_traversal_filename_is_sanitized(client: TestClient, peers: Any, name: str) -> None:
    a, b, _ = peers
    r = client.post(BASE, headers=a.headers, json=_body(b.device_id, filename=name))
    assert r.status_code == 201
    shown = r.json()["display_name"]
    assert "/" not in shown and "\\" not in shown and ".." not in shown and "\x00" not in shown


def test_idempotency_key_prevents_duplicates(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    h = {**a.headers, "Idempotency-Key": "k-1"}
    t1 = client.post(BASE, headers=h, json=_body(b.device_id)).json()["transfer_id"]
    t2 = client.post(BASE, headers=h, json=_body(b.device_id)).json()["transfer_id"]
    t3 = client.post(BASE, headers={**a.headers, "Idempotency-Key": "k-2"}, json=_body(b.device_id)).json()
    assert t1 == t2 != t3["transfer_id"]


@pytest.mark.parametrize(
    ("override", "code"),
    [
        ({"mime_type": "image/gif"}, 415),
        ({"mime_type": "application/pdf"}, 415),
        ({"size_bytes": 10_000}, 413),
        ({"size_bytes": 0}, 422),
        ({"sha256": "z" * 64}, 422),
        ({"sha256": "ab"}, 422),
    ],
)
def test_create_validation(client: TestClient, peers: Any, override: dict[str, Any], code: int) -> None:
    a, b, _ = peers
    assert client.post(BASE, headers=a.headers, json=_body(b.device_id, **override)).status_code == code


def test_non_participant_gets_404_everywhere(client: TestClient, peers: Any) -> None:
    a, b, x = peers
    tid = _offered(client, a, b)
    assert client.get(f"{BASE}/{tid}", headers=x.headers).status_code == 404
    for action in ("accept", "reject", "cancel"):
        assert client.post(f"{BASE}/{tid}/{action}", headers=x.headers).status_code == 404
    assert client.get(f"{BASE}/{tid}/content", headers=x.headers).status_code == 404
    assert client.put(f"{BASE}/{tid}/content", headers=x.headers, content=PNG).status_code == 404
    assert _state(client, a, tid) == "offered"


def test_guessed_transfer_id_matches_missing(client: TestClient, peers: Any) -> None:
    a, b, x = peers
    tid = _offered(client, a, b)
    real = client.get(f"{BASE}/{tid}", headers=x.headers)
    missing = client.get(f"{BASE}/{uuid.uuid4()}", headers=x.headers)
    assert real.status_code == missing.status_code == 404
    assert real.json() == missing.json()


def test_role_rules(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid = _offered(client, a, b)
    assert client.post(f"{BASE}/{tid}/accept", headers=a.headers).status_code == 404
    assert client.post(f"{BASE}/{tid}/reject", headers=a.headers).status_code == 404
    assert client.post(f"{BASE}/{tid}/cancel", headers=b.headers).status_code == 404
    assert client.put(f"{BASE}/{tid}/content", headers=b.headers, content=PNG).status_code == 404


def test_download_requires_valid_single_use_grant(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid = _offered(client, a, b)
    grant = client.post(f"{BASE}/{tid}/accept", headers=b.headers).json()["grant"]
    assert client.get(f"{BASE}/{tid}/content", headers=b.headers).status_code == 403
    bad = client.get(f"{BASE}/{tid}/content", headers={**b.headers, "X-Download-Grant": "forged"})
    assert bad.status_code == 403
    ok = client.get(f"{BASE}/{tid}/content", headers={**b.headers, "X-Download-Grant": grant})
    assert ok.status_code == 200
    replay = client.get(f"{BASE}/{tid}/content", headers={**b.headers, "X-Download-Grant": grant})
    assert replay.status_code in (403, 409)


def test_grant_from_other_transfer_is_refused(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    t1, t2 = _offered(client, a, b), _offered(client, a, b)
    g1 = client.post(f"{BASE}/{t1}/accept", headers=b.headers).json()["grant"]
    client.post(f"{BASE}/{t2}/accept", headers=b.headers)
    r = client.get(f"{BASE}/{t2}/content", headers={**b.headers, "X-Download-Grant": g1})
    assert r.status_code == 403


def test_grant_expires(client: TestClient, peers: Any, clock: FakeClock, container: Container) -> None:
    a, b, _ = peers
    tid = _offered(client, a, b)
    grant = client.post(f"{BASE}/{tid}/accept", headers=b.headers).json()["grant"]
    clock.advance(container.settings.download_grant_ttl_seconds)
    r = client.get(f"{BASE}/{tid}/content", headers={**b.headers, "X-Download-Grant": grant})
    assert r.status_code == 403


def test_mime_signature_mismatch(client: TestClient, peers: Any, container: Container) -> None:
    a, b, _ = peers
    tid = _create(client, a, b, data=JPEG)
    r = client.put(f"{BASE}/{tid}/content", headers=a.headers, content=JPEG)
    assert r.status_code == 415
    assert _state(client, a, tid) == "failed"
    assert _blob_count(container) == 0


def test_checksum_mismatch(client: TestClient, peers: Any, container: Container) -> None:
    a, b, _ = peers
    tid = _create(client, a, b)
    tampered = PNG[:-1] + b"\x07"
    r = client.put(f"{BASE}/{tid}/content", headers=a.headers, content=tampered)
    assert r.status_code == 422
    assert _state(client, a, tid) == "failed"
    assert _blob_count(container) == 0


def test_oversize_upload_is_cut_off(client: TestClient, peers: Any, container: Container) -> None:
    a, b, _ = peers
    tid = _create(client, a, b)
    r = client.put(f"{BASE}/{tid}/content", headers=a.headers, content=PNG + b"\x00" * 50)
    assert r.status_code == 413
    assert _blob_count(container) == 0


def test_short_upload_is_refused(client: TestClient, peers: Any, container: Container) -> None:
    a, b, _ = peers
    tid = _create(client, a, b)
    assert client.put(f"{BASE}/{tid}/content", headers=a.headers, content=PNG[:-10]).status_code == 422
    assert _blob_count(container) == 0


def test_second_upload_is_refused(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid = _offered(client, a, b)
    assert client.put(f"{BASE}/{tid}/content", headers=a.headers, content=PNG).status_code == 409


def test_receiver_checksum_mismatch_fails(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid = _offered(client, a, b)
    grant = client.post(f"{BASE}/{tid}/accept", headers=b.headers).json()["grant"]
    client.get(f"{BASE}/{tid}/content", headers={**b.headers, "X-Download-Grant": grant})
    r = client.post(f"{BASE}/{tid}/complete", headers=b.headers, json={"sha256": "0" * 64})
    assert r.status_code == 422
    assert _state(client, a, tid) == "failed"


def test_reject_and_cancel_delete_blob(client: TestClient, peers: Any, container: Container) -> None:
    a, b, _ = peers
    t1 = _offered(client, a, b)
    assert client.post(f"{BASE}/{t1}/reject", headers=b.headers).json()["state"] == "rejected"
    t2 = _offered(client, a, b)
    assert client.post(f"{BASE}/{t2}/cancel", headers=a.headers).json()["state"] == "cancelled"
    assert _blob_count(container) == 0


@pytest.mark.parametrize("action", ["accept", "reject"])
def test_no_action_after_terminal(client: TestClient, peers: Any, action: str) -> None:
    a, b, _ = peers
    tid = _offered(client, a, b)
    client.post(f"{BASE}/{tid}/cancel", headers=a.headers)
    assert client.post(f"{BASE}/{tid}/{action}", headers=b.headers).status_code == 409
    assert client.post(f"{BASE}/{tid}/cancel", headers=a.headers).status_code == 409


def test_accept_before_upload_is_refused(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    tid = _create(client, a, b)
    assert client.post(f"{BASE}/{tid}/accept", headers=b.headers).status_code == 409


def test_transfer_expires_on_access(client: TestClient, peers: Any, clock: FakeClock, container: Container) -> None:
    a, b, _ = peers
    tid = _offered(client, a, b)
    clock.advance(container.settings.transfer_ttl_seconds)
    assert _state(client, b, tid) == "expired"
    assert client.post(f"{BASE}/{tid}/accept", headers=b.headers).status_code == 409
    assert _blob_count(container) == 0


@pytest.mark.parametrize("terminal", [s for s in TransferState if s.is_terminal])
def test_terminal_states_have_no_exit(terminal: TransferState) -> None:
    for target in TransferState:
        with pytest.raises(IllegalTransition):
            transition(terminal, target)


def test_states_cannot_be_skipped() -> None:
    with pytest.raises(IllegalTransition):
        transition(TransferState.CREATED, TransferState.ACCEPTED)
    with pytest.raises(IllegalTransition):
        transition(TransferState.OFFERED, TransferState.COMPLETED)
    with pytest.raises(IllegalTransition):
        transition(TransferState.UPLOADING, TransferState.DOWNLOADING)


async def test_concurrent_accept_and_reject(container: Container, clock: FakeClock) -> None:
    now = clock.now()
    t = Transfer("t-race", "a", "b", "x.png", "image/png", 1, "0" * 64, TransferState.OFFERED, now, now)
    await container.transfers.add(t)

    def to(target: TransferState) -> Any:
        def mutate(x: Transfer) -> None:
            x.state = transition(x.state, target)

        return mutate

    results = await asyncio.gather(
        container.transfers.update("t-race", to(TransferState.ACCEPTED)),
        container.transfers.update("t-race", to(TransferState.REJECTED)),
        return_exceptions=True,
    )
    winners = [r for r in results if isinstance(r, Transfer)]
    losers = [r for r in results if isinstance(r, IllegalTransition)]
    assert len(winners) == 1 and len(losers) == 1
    final = await container.transfers.get("t-race")
    assert final is not None and final.state is winners[0].state


def test_cleanup_tolerates_failed_delete(
    client: TestClient, peers: Any, clock: FakeClock, container: Container, monkeypatch: pytest.MonkeyPatch
) -> None:
    a, b, _ = peers
    tid = _offered(client, a, b)
    clock.advance(container.settings.transfer_ttl_seconds + 1)
    real_delete = container.blobs.delete

    async def broken(key: str) -> None:
        raise OSError("disk gone")

    monkeypatch.setattr(container.blobs, "delete", broken)
    assert asyncio.run(cleanup_once(container)) == 0
    after_fail = asyncio.run(container.transfers.get(tid))
    assert after_fail is not None
    assert after_fail.state is TransferState.EXPIRED
    assert after_fail.blob_key is not None
    monkeypatch.setattr(container.blobs, "delete", real_delete)
    assert asyncio.run(cleanup_once(container)) == 1
    final = asyncio.run(container.transfers.get(tid))
    assert final is not None and final.blob_key is None
    assert _blob_count(container) == 0


def test_idempotency_key_with_a_different_payload_is_409(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    h = {**a.headers, "Idempotency-Key": "k-mismatch"}
    first = client.post(BASE, headers=h, json=_body(b.device_id))
    assert first.status_code == 201, first.text
    other_bytes = client.post(BASE, headers=h, json=_body(b.device_id, PNG + b"x"))
    assert other_bytes.status_code == 409, other_bytes.text
    other_name = client.post(BASE, headers=h, json=_body(b.device_id, filename="other.png"))
    assert other_name.status_code == 409, other_name.text
    other_held = client.post(BASE, headers=h, json=_body(b.device_id, held=True))
    assert other_held.status_code == 409, other_held.text
    again = client.post(BASE, headers=h, json=_body(b.device_id))
    assert again.json()["transfer_id"] == first.json()["transfer_id"]


def test_idempotency_race_path_checks_the_payload_too(
    client: TestClient, peers: Any, container: Any, monkeypatch: pytest.MonkeyPatch
) -> None:
    a, b, _ = peers
    h = {**a.headers, "Idempotency-Key": "k-race"}
    first = client.post(BASE, headers=h, json=_body(b.device_id))
    assert first.status_code == 201, first.text

    async def not_found(source_device_id: str, key: str) -> None:
        return None

    # Simulates a concurrent request: the lookup misses, the insert hits the unique key.
    monkeypatch.setattr(container.transfers, "find_by_idempotency", not_found)
    same = client.post(BASE, headers=h, json=_body(b.device_id))
    assert same.status_code == 201, same.text
    assert same.json()["transfer_id"] == first.json()["transfer_id"]
    different = client.post(BASE, headers=h, json=_body(b.device_id, PNG + b"y"))
    assert different.status_code == 409, different.text
