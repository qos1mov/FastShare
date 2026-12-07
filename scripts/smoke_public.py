#!/usr/bin/env python3
"""End-to-end smoke test of a running FastShare backend over its public URL.

Usage: python3 scripts/smoke_public.py https://<host>[:port]/

Standard library only. It registers two throwaway devices, pairs them, sends a
1x1 PNG from one to the other (create, upload, accept, download, sha256 check,
complete), checks 401 for a bad token and 429 with Retry-After on the per-device
transfer bucket, then revokes both devices. Exit code 0 means every step passed.
"""

from __future__ import annotations

import hashlib
import http.client
import json
import struct
import sys
import urllib.parse
import uuid
import zlib
from typing import Any

TIMEOUT = 30
MAX_RATE_PROBES = 200


class SmokeError(Exception):
    pass


def tiny_png() -> bytes:
    def chunk(kind: bytes, data: bytes) -> bytes:
        body = kind + data
        return struct.pack(">I", len(data)) + body + struct.pack(">I", zlib.crc32(body) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", 1, 1, 8, 2, 0, 0, 0)
    raw = b"\x00\xff\x80\x00"
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr) + chunk(b"IDAT", zlib.compress(raw)) + chunk(b"IEND", b"")


class Client:
    def __init__(self, base: str) -> None:
        url = urllib.parse.urlsplit(base)
        if url.scheme not in ("https", "http") or not url.hostname:
            raise SmokeError("base URL must be http(s)://host[:port]/")
        self.https = url.scheme == "https"
        self.host = url.hostname
        self.port = url.port
        self.prefix = url.path.rstrip("/")

    def call(
        self,
        method: str,
        path: str,
        *,
        token: str | None = None,
        body: Any = None,
        raw: bytes | None = None,
        headers: dict[str, str] | None = None,
    ) -> tuple[int, dict[str, str], bytes]:
        h = {"User-Agent": "fastshare-smoke/1", "Accept": "application/json"}
        data: bytes | None = None
        if body is not None:
            data = json.dumps(body).encode()
            h["Content-Type"] = "application/json"
        if raw is not None:
            data = raw
            h["Content-Type"] = "application/octet-stream"
        if token:
            h["Authorization"] = f"Bearer {token}"
        h.update(headers or {})
        conn: http.client.HTTPConnection
        if self.https:
            conn = http.client.HTTPSConnection(self.host, self.port, timeout=TIMEOUT)
        else:
            conn = http.client.HTTPConnection(self.host, self.port, timeout=TIMEOUT)
        try:
            conn.request(method, self.prefix + path, body=data, headers=h)
            r = conn.getresponse()
            return r.status, {k.lower(): v for k, v in r.getheaders()}, r.read()
        finally:
            conn.close()

    def json(self, method: str, path: str, expect: int, **kw: Any) -> Any:
        status, _, payload = self.call(method, path, **kw)
        if status != expect:
            raise SmokeError(f"{method} {path}: expected {expect}, got {status}: {payload[:200]!r}")
        return json.loads(payload) if payload else None


def step(name: str) -> None:
    print(f"ok   {name}")


def run(base: str) -> None:
    c = Client(base)
    c.json("GET", "/healthz", 200)
    step("healthz 200")
    ready = c.json("GET", "/readyz", 200)
    step(f"readyz 200 ({ready.get('status')})")

    tag = uuid.uuid4().hex[:6]
    reg = {"platform": "android", "app_version": "smoke"}
    a = c.json("POST", "/api/v1/devices/register", 201, body={**reg, "name": f"smoke-a-{tag}"})
    b = c.json("POST", "/api/v1/devices/register", 201, body={**reg, "name": f"smoke-b-{tag}"})
    ta, tb = a["token"], b["token"]
    step("register two devices")
    try:
        code = c.json("POST", "/api/v1/devices/pairing/code", 201, token=ta)["code"]
        claim = c.json("POST", "/api/v1/devices/pairing/claim", 200, token=tb, body={"code": code})
        if claim["peer_device_id"] != a["device_id"]:
            raise SmokeError("pairing returned the wrong peer")
        step("pair")

        content = tiny_png()
        digest = hashlib.sha256(content).hexdigest()
        create = {
            "target_device_id": b["device_id"],
            "filename": "smoke.png",
            "mime_type": "image/png",
            "size_bytes": len(content),
            "sha256": digest,
            "held": False,
        }
        key = {"Idempotency-Key": uuid.uuid4().hex}
        t = c.json("POST", "/api/v1/transfers", 201, token=ta, body=create, headers=key)
        tid = t["transfer_id"]
        step("create transfer")
        up = c.json("PUT", f"/api/v1/transfers/{tid}/content", 200, token=ta, raw=content)
        step(f"upload ({up['state']})")
        grant = c.json("POST", f"/api/v1/transfers/{tid}/accept", 200, token=tb)["grant"]
        step("accept")
        status, headers, got = c.call(
            "GET", f"/api/v1/transfers/{tid}/content", token=tb, headers={"X-Download-Grant": grant}
        )
        if status != 200:
            raise SmokeError(f"download: expected 200, got {status}")
        if hashlib.sha256(got).hexdigest() != digest or headers.get("x-content-sha256") != digest:
            raise SmokeError("download: sha256 mismatch")
        step("download, sha256 matches")
        done = c.json("POST", f"/api/v1/transfers/{tid}/complete", 200, token=tb, body={"sha256": digest})
        if done["state"] != "completed":
            raise SmokeError(f"complete: state {done['state']}")
        step("complete")

        wrong = uuid.uuid4().hex
        status, _, _ = c.call("GET", "/api/v1/devices", token=wrong)
        if status != 401:
            raise SmokeError(f"bad token: expected 401, got {status}")
        step("bad token 401")

        for i in range(MAX_RATE_PROBES):
            status, headers, _ = c.call("GET", "/api/v1/transfers/incoming", token=tb)
            if status == 429:
                retry = headers.get("retry-after", "")
                if not retry.isdigit():
                    raise SmokeError("429 without a numeric Retry-After")
                step(f"429 after {i + 1} calls, Retry-After {retry}")
                break
            if status != 200:
                raise SmokeError(f"rate probe: unexpected {status}")
        else:
            raise SmokeError(f"no 429 within {MAX_RATE_PROBES} calls")
    finally:
        for tok in (ta, tb):
            c.call("POST", "/api/v1/devices/me/revoke", token=tok)
        step("revoke both devices")


def main(argv: list[str]) -> int:
    if len(argv) != 2 or not argv[1].startswith(("https://", "http://")):
        sys.stderr.write("usage: smoke_public.py <base-url>\n")
        return 2
    try:
        run(argv[1])
    except (SmokeError, OSError, http.client.HTTPException) as e:
        sys.stderr.write(f"FAIL {e}\n")
        return 1
    sys.stdout.write("SMOKE PASSED\n")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
