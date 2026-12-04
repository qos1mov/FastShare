"""GET /api/v1/app/version: update metadata served only for an allowlisted, safe APK URL."""

from __future__ import annotations

import pytest
from fastapi.testclient import TestClient

from app.api.v1.app_version import apk_url_allowed
from app.container import Container

GOOD = "https://github.com/qos1mov/FastShare/releases/download/v1.0.0/app-release.apk"
SHA = "a" * 64
CERT = "b" * 64


def _configure(container: Container, url: str) -> None:
    s = container.settings
    s.app_latest_version_code = 2
    s.app_latest_version_name = "1.0.0"
    s.app_min_supported_version_code = 1
    s.app_update_mandatory = True
    s.app_update_notes = "notes"
    s.app_apk_url = url
    s.app_apk_sha256 = SHA
    s.app_signing_cert_sha256 = CERT


def test_defaults_serve_no_apk(client: TestClient) -> None:
    body = client.get("/api/v1/app/version").json()
    assert body["apkUrl"] is None
    assert body["apkSha256"] is None


def test_allowlisted_release_url_is_served(client: TestClient, container: Container) -> None:
    _configure(container, GOOD)
    r = client.get("/api/v1/app/version")
    assert r.status_code == 200
    body = r.json()
    assert body["apkUrl"] == GOOD
    assert body["apkSha256"] == SHA
    assert body["signingCertSha256"] == CERT
    assert body["latestVersionCode"] == 2
    assert body["mandatory"] is True


@pytest.mark.parametrize(
    "url",
    [
        "http://github.com/qos1mov/FastShare/releases/download/v1/app.apk",
        "https://evil.com/qos1mov/FastShare/releases/app.apk",
        "https://github.com@evil.com/qos1mov/FastShare/releases/app.apk",
        "https://user:pw@github.com/qos1mov/FastShare/releases/app.apk",
        "https://github.com.evil.com/qos1mov/FastShare/releases/app.apk",
        "https://github.com/other/repo/releases/download/v1/app.apk",
        "https://github.com/qos1mov/FastShare/releases/../../evil/app.apk",
        "https://github.com:8443/qos1mov/FastShare/releases/app.apk",
        "https://github.com:notaport/x",
        "not a url",
    ],
)
def test_unsafe_url_is_not_served(client: TestClient, container: Container, url: str) -> None:
    _configure(container, url)
    assert not apk_url_allowed(url, container.settings)
    body = client.get("/api/v1/app/version").json()
    assert body["apkUrl"] is None
    assert body["apkSha256"] is None


def test_objects_host_allowed(container: Container) -> None:
    assert apk_url_allowed("https://objects.githubusercontent.com/a/b.apk", container.settings)
