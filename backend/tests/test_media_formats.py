"""Every supported image format survives a transfer byte for byte (EXIF included)."""

from __future__ import annotations

from typing import Any

import pytest
from fastapi.testclient import TestClient

from app.media import detect_image_mime, mime_matches
from tests.conftest import PNG, sha256

BASE = "/api/v1/transfers"

# JPEG with an APP1 Exif segment (big-endian TIFF header) and an end marker.
JPEG_EXIF = b"\xff\xd8\xff\xe1\x00\x16Exif\x00\x00MM\x00*\x00\x00\x00\x08\x00\x00\x00\x00" + b"\x11" * 64 + b"\xff\xd9"
WEBP = b"RIFF" + (4 + 72).to_bytes(4, "little") + b"WEBPVP8 " + b"\x22" * 64
HEIC = b"\x00\x00\x00\x18ftypheic\x00\x00\x00\x00mif1heic" + b"\x33" * 64
HEIF = b"\x00\x00\x00\x18ftypmif1\x00\x00\x00\x00mif1heic" + b"\x44" * 64

FORMATS = [
    ("photo.jpg", "image/jpeg", JPEG_EXIF),
    ("photo.png", "image/png", PNG),
    ("photo.webp", "image/webp", WEBP),
    ("photo.heic", "image/heic", HEIC),
    ("photo.heif", "image/heif", HEIF),
]


def _round_trip(client: TestClient, peers: Any, filename: str, mime: str, data: bytes) -> bytes:
    a, b, _ = peers
    body = {
        "target_device_id": b.device_id,
        "filename": filename,
        "mime_type": mime,
        "size_bytes": len(data),
        "sha256": sha256(data),
    }
    r = client.post(BASE, headers=a.headers, json=body)
    assert r.status_code == 201, r.text
    tid = r.json()["transfer_id"]
    r = client.put(f"{BASE}/{tid}/content", headers=a.headers, content=data)
    assert r.status_code == 200, r.text
    assert r.json()["state"] == "offered"
    grant = client.post(f"{BASE}/{tid}/accept", headers=b.headers).json()["grant"]
    r = client.get(f"{BASE}/{tid}/content", headers={**b.headers, "X-Download-Grant": grant})
    assert r.status_code == 200, r.text
    assert r.headers["X-Content-SHA256"] == sha256(data)
    done = client.post(f"{BASE}/{tid}/complete", headers=b.headers, json={"sha256": sha256(data)})
    assert done.json()["state"] == "completed"
    return r.content


@pytest.mark.parametrize(("filename", "mime", "data"), FORMATS, ids=[m for _, m, _ in FORMATS])
def test_every_format_round_trips_byte_for_byte(
    client: TestClient, peers: Any, filename: str, mime: str, data: bytes
) -> None:
    assert _round_trip(client, peers, filename, mime, data) == data


def test_jpeg_exif_segment_is_kept(client: TestClient, peers: Any) -> None:
    got = _round_trip(client, peers, "photo.jpg", "image/jpeg", JPEG_EXIF)
    assert got[2:4] == b"\xff\xe1"
    assert got[6:12] == b"Exif\x00\x00"


def test_heif_family_declared_heic_is_accepted(client: TestClient, peers: Any) -> None:
    assert _round_trip(client, peers, "photo.heic", "image/heic", HEIF) == HEIF


@pytest.mark.parametrize(("_name", "mime", "data"), FORMATS, ids=[m for _, m, _ in FORMATS])
def test_detect_image_mime_recognises_each_format(_name: str, mime: str, data: bytes) -> None:
    assert detect_image_mime(data[:16]) == mime


@pytest.mark.parametrize("head", [b"GIF89a" + b"\x00" * 10, b"\xff\xd8", b"", b"RIFF\x00\x00\x00\x00WAVE"])
def test_detect_image_mime_refuses_other_bytes(head: bytes) -> None:
    assert detect_image_mime(head) is None


def test_mime_matches_rules() -> None:
    assert mime_matches("image/heic", "image/heif")
    assert mime_matches("image/heif", "image/heic")
    assert not mime_matches("image/png", "image/jpeg")
    assert not mime_matches("image/png", None)
