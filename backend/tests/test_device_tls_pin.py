"""LAN TLS certificate pins: first pin wins, peers see it, bad input refused."""

from __future__ import annotations

from typing import Any

from fastapi.testclient import TestClient

URL = "/api/v1/devices/me/tls-pin"
PIN = "a" * 64
OTHER = "b" * 64


def _peers(body: Any) -> list[dict[str, Any]]:
    if isinstance(body, list):
        return body
    return next(v for v in body.values() if isinstance(v, list))


def test_first_pin_wins_and_same_pin_is_idempotent(client: TestClient, register: Any) -> None:
    a = register("A")
    assert client.put(URL, headers=a.headers, json={"tls_pin": PIN}).status_code == 204
    assert client.put(URL, headers=a.headers, json={"tls_pin": PIN}).status_code == 204
    r = client.put(URL, headers=a.headers, json={"tls_pin": OTHER})
    assert r.status_code == 409, r.text


def test_bad_pin_and_missing_auth_are_refused(client: TestClient, register: Any) -> None:
    a = register("A")
    for bad in ("A" * 64, "a" * 63, "g" * 64, ""):
        assert client.put(URL, headers=a.headers, json={"tls_pin": bad}).status_code == 422, bad
    assert client.put(URL, json={"tls_pin": PIN}).status_code == 401


def test_paired_peer_sees_the_pin(client: TestClient, register: Any, pair: Any) -> None:
    a, b = register("A"), register("B")
    pair(a, b)
    assert client.put(URL, headers=a.headers, json={"tls_pin": PIN}).status_code == 204
    peers = _peers(client.get("/api/v1/devices", headers=b.headers).json())
    mine = [p for p in peers if p["device_id"] == a.device_id]
    assert mine and mine[0]["tls_pin"] == PIN
