"""Published release: version info is mandatory and the APK is served by this backend."""

from __future__ import annotations

import hashlib
import json
from pathlib import Path
from typing import Any

import pytest
from fastapi.testclient import TestClient

from app.container import Container

BASE = "https://phones.example.test:8443/"
CERT = "c" * 64
APK = b"PK\x03\x04 not a real apk, only bytes to serve"


def _publish(root: Path, **override: Any) -> dict[str, Any]:
    (root / "FastShare-0.1.131.apk").write_bytes(APK)
    meta: dict[str, Any] = {
        "version_code": 10131,
        "version_name": "0.1.131",
        "sha256": hashlib.sha256(APK).hexdigest(),
        "cert_sha256": CERT,
        "file": "FastShare-0.1.131.apk",
    }
    meta.update(override)
    (root / "latest.json").write_text(json.dumps(meta), encoding="utf-8")
    return meta


def _configure(container: Container, root: Path, base: str = BASE) -> None:
    container.settings.app_release_dir = str(root)
    container.settings.public_base_url = base


def test_published_release_is_mandatory_and_points_at_this_server(
    client: TestClient, container: Container, tmp_path: Path
) -> None:
    meta = _publish(tmp_path)
    _configure(container, tmp_path)
    body = client.get("/api/v1/app/version").json()
    assert body["latestVersionCode"] == 10131
    assert body["latestVersionName"] == "0.1.131"
    assert body["minSupportedVersionCode"] == 10131
    assert body["mandatory"] is True
    assert body["apkUrl"] == BASE + "api/v1/app/apk"
    assert body["apkSha256"] == meta["sha256"]
    assert body["signingCertSha256"] == CERT


def test_published_apk_is_downloadable_with_its_hash(client: TestClient, container: Container, tmp_path: Path) -> None:
    meta = _publish(tmp_path)
    _configure(container, tmp_path)
    r = client.get("/api/v1/app/apk")
    assert r.status_code == 200
    assert r.content == APK
    assert r.headers["content-type"] == "application/vnd.android.package-archive"
    assert r.headers["x-content-sha256"] == meta["sha256"]
    assert r.headers["cache-control"] == "no-store"


def test_no_release_dir_keeps_the_old_behaviour(client: TestClient) -> None:
    body = client.get("/api/v1/app/version").json()
    assert body["apkUrl"] is None
    assert body["mandatory"] is False
    assert client.get("/api/v1/app/apk").status_code == 404


@pytest.mark.parametrize(
    "override",
    [
        {"sha256": "z" * 64},
        {"cert_sha256": "short"},
        {"version_code": True},
        {"version_code": 0},
        {"version_name": "latest"},
        {"file": "../server.env.apk"},
        {"file": "sub/app.apk"},
        {"file": "app.txt"},
        {"file": "missing.apk"},
    ],
)
def test_invalid_latest_json_publishes_nothing(
    client: TestClient, container: Container, tmp_path: Path, override: dict[str, Any]
) -> None:
    _publish(tmp_path, **override)
    _configure(container, tmp_path)
    body = client.get("/api/v1/app/version").json()
    assert body["apkUrl"] is None
    assert body["mandatory"] is False
    assert client.get("/api/v1/app/apk").status_code == 404


@pytest.mark.parametrize("name", ["sub/app.apk", "app.txt", ".hidden.apk", "a b.apk"])
def test_existing_file_with_unsafe_name_is_not_served(
    client: TestClient, container: Container, tmp_path: Path, name: str
) -> None:
    target = tmp_path / name
    target.parent.mkdir(parents=True, exist_ok=True)
    target.write_bytes(APK)
    _publish(tmp_path, file=name)
    _configure(container, tmp_path)
    assert client.get("/api/v1/app/version").json()["apkUrl"] is None
    assert client.get("/api/v1/app/apk").status_code == 404


def test_unreadable_latest_json_publishes_nothing(client: TestClient, container: Container, tmp_path: Path) -> None:
    (tmp_path / "latest.json").write_text("{not json", encoding="utf-8")
    _configure(container, tmp_path)
    assert client.get("/api/v1/app/version").json()["apkUrl"] is None
    assert client.get("/api/v1/app/apk").status_code == 404


def test_plain_http_base_url_is_not_used(client: TestClient, container: Container, tmp_path: Path) -> None:
    _publish(tmp_path)
    _configure(container, tmp_path, base="http://phones.example.test/")
    body = client.get("/api/v1/app/version").json()
    assert body["apkUrl"] is None
    assert body["mandatory"] is False
