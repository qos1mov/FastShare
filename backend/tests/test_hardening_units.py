"""Failure paths of the rate limiter, the cleanup pass and the token/name helpers."""

from __future__ import annotations

import asyncio
import logging
from types import SimpleNamespace
from typing import Any

import pytest

from app.cleanup import cleanup_loop, cleanup_once
from app.domain.transfer_state import IllegalTransition, TransferState
from app.ratelimit import TokenBucketLimiter
from app.security import (
    hash_token,
    new_pairing_code,
    normalize_pairing_code,
    sanitize_display_name,
    tokens_match,
)
from app.storage.base import NotFound


class Clock:
    def __init__(self) -> None:
        self.t = 0.0

    def __call__(self) -> float:
        return self.t


# --- rate limiter eviction -------------------------------------------------


async def test_full_table_evicts_the_oldest_key_which_comes_back_with_a_full_bucket() -> None:
    clock = Clock()
    lim = TokenBucketLimiter(per_minute=1, clock=clock, max_keys=2)
    assert await lim.acquire("a") == 0
    assert await lim.acquire("a") >= 1
    clock.t = 1.0
    assert await lim.acquire("b") == 0
    clock.t = 2.0
    assert await lim.acquire("c") == 0
    assert set(lim._buckets) == {"b", "c"}
    clock.t = 3.0
    # "b" is now the oldest; "a" was forgotten, so it gets a fresh bucket.
    assert await lim.acquire("a") == 0
    assert set(lim._buckets) == {"c", "a"}


async def test_eviction_drops_every_fully_refilled_key_first() -> None:
    clock = Clock()
    lim = TokenBucketLimiter(per_minute=60, clock=clock, max_keys=3)
    for key in ("a", "b", "c"):
        assert await lim.acquire(key) == 0
    clock.t = 61.0
    assert await lim.acquire("d") == 0
    assert set(lim._buckets) == {"d"}


def test_rate_must_be_positive() -> None:
    with pytest.raises(ValueError):
        TokenBucketLimiter(per_minute=0, clock=Clock())


# --- cleanup ---------------------------------------------------------------


class FakeTransfers:
    def __init__(self, items: list[SimpleNamespace], fail: dict[str, Exception] | None = None) -> None:
        self.items = {t.transfer_id: t for t in items}
        self.fail = fail or {}

    async def list_expired(self, now: Any) -> list[SimpleNamespace]:
        return list(self.items.values())

    async def update(self, transfer_id: str, fn: Any) -> SimpleNamespace:
        if transfer_id in self.fail:
            raise self.fail[transfer_id]
        t = self.items[transfer_id]
        fn(t)
        return t


class FakeBlobs:
    def __init__(self, broken: set[str]) -> None:
        self.broken = broken
        self.deleted: list[str] = []

    async def delete(self, key: str) -> None:
        if key in self.broken:
            raise OSError("disk gone")
        self.deleted.append(key)


def transfer(tid: str, blob: str | None, state: TransferState = TransferState.OFFERED) -> SimpleNamespace:
    return SimpleNamespace(transfer_id=tid, state=state, blob_key=blob, updated_at=None)


def container(transfers: FakeTransfers, blobs: FakeBlobs, interval: float = 0.01) -> Any:
    return SimpleNamespace(
        transfers=transfers,
        blobs=blobs,
        now=lambda: "now",
        settings=SimpleNamespace(cleanup_interval_seconds=interval),
    )


async def test_cleanup_skips_gone_illegal_and_blobless_and_keeps_a_blob_whose_delete_failed(
    caplog: pytest.LogCaptureFixture,
) -> None:
    ok = transfer("ok", "blob-ok")
    broken = transfer("broken", "blob-broken")
    items = [ok, broken, transfer("gone", "blob-gone"), transfer("illegal", "blob-illegal"), transfer("bare", None)]
    repo = FakeTransfers(
        items,
        fail={"gone": NotFound("gone"), "illegal": IllegalTransition(TransferState.COMPLETED, TransferState.EXPIRED)},
    )
    blobs = FakeBlobs(broken={"blob-broken"})
    with caplog.at_level(logging.ERROR, logger="fastshare.cleanup"):
        deleted = await cleanup_once(container(repo, blobs))
    assert deleted == 1
    assert blobs.deleted == ["blob-ok"]
    assert ok.blob_key is None
    assert ok.state is TransferState.EXPIRED
    # A failed delete keeps the key so the next pass retries it.
    assert broken.blob_key == "blob-broken"
    assert any("blob delete failed" in r.getMessage() for r in caplog.records)


async def test_cleanup_loop_survives_a_failed_pass_and_stops_on_request(caplog: pytest.LogCaptureFixture) -> None:
    stop = asyncio.Event()
    calls = 0

    class Flaky(FakeTransfers):
        async def list_expired(self, now: Any) -> list[SimpleNamespace]:
            nonlocal calls
            calls += 1
            if calls == 1:
                raise RuntimeError("database is starting up")
            stop.set()
            return []

    with caplog.at_level(logging.ERROR, logger="fastshare.cleanup"):
        await asyncio.wait_for(cleanup_loop(container(Flaky([]), FakeBlobs(set())), stop), timeout=5)
    assert calls == 2
    assert any("cleanup pass failed" in r.getMessage() for r in caplog.records)


# --- security helpers ------------------------------------------------------


def test_tokens_match_only_the_right_token() -> None:
    stored = hash_token("secret-a")
    assert tokens_match("secret-a", stored)
    assert not tokens_match("secret-b", stored)
    assert not tokens_match("", stored)


@pytest.mark.parametrize("length", [5, 9, 0])
def test_pairing_code_length_is_bounded(length: int) -> None:
    with pytest.raises(ValueError):
        new_pairing_code(length)


def test_pairing_code_uses_the_unambiguous_alphabet_and_normalizes() -> None:
    code = new_pairing_code(6)
    assert len(code) == 6
    assert not set(code) & set("0O1IL")
    assert normalize_pairing_code(" ab-cd ef ") == "ABCDEF"


@pytest.mark.parametrize(
    ("raw", "expected"),
    [
        ("../../etc/passwd", "passwd"),
        ("C:\\Users\\x\\pic.jpg", "pic.jpg"),
        ("...", "photo"),
        ("", "photo"),
        ("a..b.jpg", "a.b.jpg"),
        ("ra<b>d.png", "ra_b_d.png"),
    ],
)
def test_display_names_are_safe(raw: str, expected: str) -> None:
    assert sanitize_display_name(raw) == expected


def test_display_name_is_truncated() -> None:
    assert len(sanitize_display_name("x" * 500, max_length=40)) == 40
