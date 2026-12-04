"""Opaque tokens, pairing codes and filename sanitizing.

Raw tokens are returned to the client once and never stored or logged; only
their SHA-256 hex digest is persisted.
"""

from __future__ import annotations

import hashlib
import hmac
import re
import secrets
import unicodedata

# Unambiguous alphabet: no 0/O or 1/I/L.
_PAIRING_ALPHABET = "ABCDEFGHJKMNPQRSTUVWXYZ23456789"
_SHA256_HEX = re.compile(r"^[0-9a-f]{64}$")
_UNSAFE_NAME_CHARS = re.compile(r"[^A-Za-z0-9._ -]")


def new_token() -> str:
    return secrets.token_urlsafe(32)


def hash_token(token: str) -> str:
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def tokens_match(token: str, stored_hash: str) -> bool:
    return hmac.compare_digest(hash_token(token), stored_hash)


def new_pairing_code(length: int = 8) -> str:
    if not 6 <= length <= 8:
        raise ValueError("pairing code length must be 6..8")
    return "".join(secrets.choice(_PAIRING_ALPHABET) for _ in range(length))


def normalize_pairing_code(code: str) -> str:
    return code.strip().upper().replace("-", "").replace(" ", "")


def is_sha256_hex(value: str) -> bool:
    return bool(_SHA256_HEX.fullmatch(value))


def sanitize_display_name(name: str, max_length: int = 120) -> str:
    """Return a display-only filename. Storage keys are server UUIDs, never this."""
    base = unicodedata.normalize("NFKC", name).replace("\\", "/").split("/")[-1]
    base = _UNSAFE_NAME_CHARS.sub("_", base).strip(" .")
    base = re.sub(r"\.{2,}", ".", base)
    if not base:
        base = "photo"
    return base[:max_length]
