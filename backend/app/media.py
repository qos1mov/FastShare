"""Image type detection from magic bytes.

The declared MIME type must agree with the bytes actually uploaded; a client
label alone is never trusted.
"""

from __future__ import annotations

_HEIC_BRANDS = {b"heic", b"heix", b"hevc", b"hevx", b"heim", b"heis"}
_HEIF_BRANDS = {b"mif1", b"msf1"}

# Bytes needed to recognise every supported format.
SNIFF_BYTES = 16


def detect_image_mime(head: bytes) -> str | None:
    if head.startswith(b"\xff\xd8\xff"):
        return "image/jpeg"
    if head.startswith(b"\x89PNG\r\n\x1a\n"):
        return "image/png"
    if len(head) >= 12 and head[0:4] == b"RIFF" and head[8:12] == b"WEBP":
        return "image/webp"
    if len(head) >= 12 and head[4:8] == b"ftyp":
        brand = head[8:12]
        if brand in _HEIC_BRANDS:
            return "image/heic"
        if brand in _HEIF_BRANDS:
            return "image/heif"
    return None


def mime_matches(declared: str, detected: str | None) -> bool:
    if detected is None:
        return False
    heif_family = {"image/heic", "image/heif"}
    if declared in heif_family and detected in heif_family:
        return True
    return declared == detected
