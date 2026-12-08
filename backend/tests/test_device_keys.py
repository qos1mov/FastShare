"""Device public keys: published once, visible to paired peers only, never swapped."""

from __future__ import annotations

from typing import Any

from fastapi.testclient import TestClient

KEY_PATH = "/api/v1/devices/me/public-key"
KEY_A = "CAESAhsdk1-Aa_" + "a" * 30
KEY_B = "CAESAhsdk1-Bb_" + "b" * 30


def _peer_keys(client: TestClient, who: Any) -> dict[str, Any]:
    r = client.get("/api/v1/devices", headers=who.headers)
    assert r.status_code == 200, r.text
    return {p["device_id"]: p["public_key"] for p in r.json()}


def test_peer_sees_the_published_key(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    assert _peer_keys(client, b)[a.device_id] is None
    assert client.put(KEY_PATH, headers=a.headers, json={"public_key": KEY_A}).status_code == 204
    assert _peer_keys(client, b)[a.device_id] == KEY_A


def test_same_key_again_is_accepted(client: TestClient, peers: Any) -> None:
    a, _, _ = peers
    assert client.put(KEY_PATH, headers=a.headers, json={"public_key": KEY_A}).status_code == 204
    assert client.put(KEY_PATH, headers=a.headers, json={"public_key": KEY_A}).status_code == 204


def test_a_different_key_cannot_replace_the_first(client: TestClient, peers: Any) -> None:
    a, b, _ = peers
    assert client.put(KEY_PATH, headers=a.headers, json={"public_key": KEY_A}).status_code == 204
    assert client.put(KEY_PATH, headers=a.headers, json={"public_key": KEY_B}).status_code == 409
    assert _peer_keys(client, b)[a.device_id] == KEY_A


def test_unpaired_device_does_not_see_the_key(client: TestClient, peers: Any) -> None:
    a, _, x = peers
    client.put(KEY_PATH, headers=a.headers, json={"public_key": KEY_A})
    assert a.device_id not in _peer_keys(client, x)


def test_key_requires_auth_and_a_valid_shape(client: TestClient, peers: Any) -> None:
    a, _, _ = peers
    assert client.put(KEY_PATH, json={"public_key": KEY_A}).status_code == 401
    for bad in ("short", "has spaces in it!!!!", "x" * 1025, "pad=" + "a" * 20):
        assert client.put(KEY_PATH, headers=a.headers, json={"public_key": bad}).status_code == 422, bad
