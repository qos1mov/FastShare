"""Device identity, tokens, rate limits, presence and pairing."""

from __future__ import annotations

from pathlib import Path
from typing import Any

import pytest
from fastapi.testclient import TestClient

from app.config import Profile, Settings
from app.container import Container, build_memory_container
from app.main import create_app
from app.security import hash_token
from tests.conftest import FakeClock


def test_register_returns_opaque_token(client: TestClient) -> None:
    r = client.post("/api/v1/devices/register", json={"name": "Pixel"})
    assert r.status_code == 201
    body = r.json()
    assert len(body["token"]) >= 40
    assert body["device_id"]
    assert "expires_at" in body


def test_register_validates_name(client: TestClient) -> None:
    assert client.post("/api/v1/devices/register", json={"name": ""}).status_code == 422
    assert client.post("/api/v1/devices/register", json={"name": "x" * 65}).status_code == 422
    assert client.post("/api/v1/devices/register", json={"name": "a", "platform": "../x"}).status_code == 422


def test_raw_token_is_never_stored(client: TestClient, container: Container, register: Any) -> None:
    d = register()
    stored = container.tokens._items  # type: ignore[attr-defined]
    assert d.token not in stored
    assert hash_token(d.token) in stored
    assert all(d.token not in repr(v) for v in stored.values())


def test_endpoints_require_auth(client: TestClient) -> None:
    for path in ("/api/v1/devices/me/heartbeat", "/api/v1/devices/me/rotate", "/api/v1/devices/pairing/code"):
        assert client.post(path).status_code == 401
    assert client.get("/api/v1/devices").status_code == 401
    assert client.get("/api/v1/devices", headers={"Authorization": "Bearer nope"}).status_code == 401
    assert client.get("/api/v1/devices", headers={"Authorization": "Basic abc"}).status_code == 401


def test_token_expiry_boundary(client: TestClient, register: Any, clock: FakeClock, settings: Settings) -> None:
    d = register()
    clock.advance(settings.token_ttl_seconds - 1)
    assert client.get("/api/v1/devices", headers=d.headers).status_code == 200
    clock.advance(1)
    assert client.get("/api/v1/devices", headers=d.headers).status_code == 401


def test_rotate_invalidates_old_token(client: TestClient, register: Any) -> None:
    d = register()
    r = client.post("/api/v1/devices/me/rotate", headers=d.headers)
    assert r.status_code == 200
    new = r.json()["token"]
    assert new != d.token
    assert client.get("/api/v1/devices", headers=d.headers).status_code == 401
    assert client.get("/api/v1/devices", headers={"Authorization": f"Bearer {new}"}).status_code == 200


def test_revoke_disables_device(client: TestClient, register: Any) -> None:
    d = register()
    assert client.post("/api/v1/devices/me/revoke", headers=d.headers).status_code == 204
    assert client.get("/api/v1/devices", headers=d.headers).status_code == 401


def test_registration_rate_limit(tmp_path: Path) -> None:
    clock = FakeClock()
    s = Settings(profile=Profile.TEST, blob_local_dir=str(tmp_path), register_rate_per_ip_per_minute=3)
    app = create_app(s, build_memory_container(s, now=clock.now, monotonic=clock.monotonic))
    with TestClient(app) as c:
        codes = [c.post("/api/v1/devices/register", json={"name": "p"}).status_code for _ in range(4)]
        assert codes == [201, 201, 201, 429]
        clock.advance(60)
        assert c.post("/api/v1/devices/register", json={"name": "p"}).status_code == 201


def test_global_rate_limit(tmp_path: Path) -> None:
    clock = FakeClock()
    s = Settings(
        profile=Profile.TEST,
        blob_local_dir=str(tmp_path),
        register_rate_per_ip_per_minute=100,
        register_rate_global_per_minute=2,
    )
    app = create_app(s, build_memory_container(s, now=clock.now, monotonic=clock.monotonic))
    with TestClient(app) as c:
        codes = [c.post("/api/v1/devices/register", json={"name": "p"}).status_code for _ in range(3)]
        assert codes == [201, 201, 429]


def test_list_is_scoped_to_paired_devices(client: TestClient, register: Any, pair: Any) -> None:
    a, b, x = register("A"), register("B"), register("X")
    assert client.get("/api/v1/devices", headers=a.headers).json() == []
    pair(a, b)
    ids_a = [d["device_id"] for d in client.get("/api/v1/devices", headers=a.headers).json()]
    ids_b = [d["device_id"] for d in client.get("/api/v1/devices", headers=b.headers).json()]
    assert ids_a == [b.device_id]
    assert ids_b == [a.device_id]
    assert client.get("/api/v1/devices", headers=x.headers).json() == []


def test_revoked_peer_disappears_from_list(client: TestClient, register: Any, pair: Any) -> None:
    a, b = register("A"), register("B")
    pair(a, b)
    client.post("/api/v1/devices/me/revoke", headers=b.headers)
    assert client.get("/api/v1/devices", headers=a.headers).json() == []


def test_heartbeat_presence_expires(client: TestClient, register: Any, pair: Any, clock: FakeClock) -> None:
    a, b = register("A"), register("B")
    pair(a, b)
    assert client.post("/api/v1/devices/me/heartbeat", headers=b.headers).json() == {"online": True}
    assert client.get("/api/v1/devices", headers=a.headers).json()[0]["online"] is True
    clock.advance(61)
    assert client.get("/api/v1/devices", headers=a.headers).json()[0]["online"] is False


def test_pairing_code_single_use(client: TestClient, register: Any) -> None:
    a, b, c = register("A"), register("B"), register("C")
    code = client.post("/api/v1/devices/pairing/code", headers=b.headers).json()["code"]
    assert client.post("/api/v1/devices/pairing/claim", headers=a.headers, json={"code": code}).status_code == 200
    assert client.post("/api/v1/devices/pairing/claim", headers=c.headers, json={"code": code}).status_code == 404


def test_pairing_code_expires(client: TestClient, register: Any, clock: FakeClock, settings: Settings) -> None:
    a, b = register("A"), register("B")
    code = client.post("/api/v1/devices/pairing/code", headers=b.headers).json()["code"]
    clock.advance(settings.pairing_code_ttl_seconds)
    assert client.post("/api/v1/devices/pairing/claim", headers=a.headers, json={"code": code}).status_code == 404


def test_cannot_pair_with_self(client: TestClient, register: Any) -> None:
    a = register("A")
    code = client.post("/api/v1/devices/pairing/code", headers=a.headers).json()["code"]
    assert client.post("/api/v1/devices/pairing/claim", headers=a.headers, json={"code": code}).status_code == 400


def test_unknown_pairing_code(client: TestClient, register: Any) -> None:
    a = register("A")
    r = client.post("/api/v1/devices/pairing/claim", headers=a.headers, json={"code": "ZZZZZZZZ"})
    assert r.status_code == 404


def test_pairing_code_from_revoked_device(client: TestClient, register: Any) -> None:
    a, b = register("A"), register("B")
    code = client.post("/api/v1/devices/pairing/code", headers=b.headers).json()["code"]
    client.post("/api/v1/devices/me/revoke", headers=b.headers)
    assert client.post("/api/v1/devices/pairing/claim", headers=a.headers, json={"code": code}).status_code == 404


def test_device_list_pages_by_device_id(client: TestClient, register: Any, pair: Any) -> None:
    a = register("A")
    others = [register(f"P{i}") for i in range(4)]
    for o in others:
        pair(a, o)
    want = sorted(o.device_id for o in others)
    full = client.get("/api/v1/devices", headers=a.headers).json()
    assert [d["device_id"] for d in full] == want
    seen: list[str] = []
    after: str | None = None
    for _ in range(10):  # bounded: a broken cursor must fail, not hang
        params: dict[str, Any] = {"limit": 3}
        if after is not None:
            params["after"] = after
        page = client.get("/api/v1/devices", headers=a.headers, params=params).json()
        assert len(page) <= 3
        if not page:
            break
        seen += [d["device_id"] for d in page]
        after = page[-1]["device_id"]
    assert seen == want


def test_device_list_page_skips_revoked_without_shrinking(client: TestClient, register: Any, pair: Any) -> None:
    a = register("A")
    others = [register(f"R{i}") for i in range(4)]
    for o in others:
        pair(a, o)
    ordered = sorted(others, key=lambda o: o.device_id)
    assert client.post("/api/v1/devices/me/revoke", headers=ordered[0].headers).status_code == 204
    page = client.get("/api/v1/devices", headers=a.headers, params={"limit": 2}).json()
    assert [d["device_id"] for d in page] == [ordered[1].device_id, ordered[2].device_id]


@pytest.mark.parametrize("limit", [0, 201, -1])
def test_device_list_rejects_bad_limit(client: TestClient, register: Any, limit: int) -> None:
    a = register("A")
    assert client.get("/api/v1/devices", headers=a.headers, params={"limit": limit}).status_code == 422
