"""In-memory stores for the dev and test profiles.

Every read-modify-write runs under one asyncio.Lock per store, so concurrent
accept and reject on the same transfer cannot both succeed.
"""

from __future__ import annotations

import asyncio
import copy
import inspect
import os
from collections.abc import AsyncIterator, Awaitable, Callable
from datetime import datetime
from pathlib import Path

from app.domain.transfer_state import TransferState
from app.storage.base import (
    AlreadyExists,
    Device,
    DownloadGrant,
    NotFound,
    PairingCode,
    Preload,
    TokenRecord,
    Transfer,
)

Clock = Callable[[], float]


class MemoryDeviceRepo:
    def __init__(self) -> None:
        self._items: dict[str, Device] = {}
        self._lock = asyncio.Lock()

    async def add(self, device: Device) -> None:
        async with self._lock:
            self._items[device.device_id] = copy.copy(device)

    async def get(self, device_id: str) -> Device | None:
        item = self._items.get(device_id)
        return copy.copy(item) if item else None

    async def revoke(self, device_id: str) -> None:
        async with self._lock:
            if device_id in self._items:
                self._items[device_id].revoked = True

    async def set_public_key(self, device_id: str, public_key: str) -> bool:
        """First key wins; publishing the same key again is allowed, a different one is not."""
        async with self._lock:
            item = self._items.get(device_id)
            if item is None or item.public_key not in (None, public_key):
                return False
            item.public_key = public_key
            return True

    async def set_tls_pin(self, device_id: str, tls_pin: str) -> bool:
        """First pin wins; the same pin again is allowed, a different one is not."""
        async with self._lock:
            item = self._items.get(device_id)
            if item is None or item.tls_pin not in (None, tls_pin):
                return False
            item.tls_pin = tls_pin
            return True


class MemoryTokenRepo:
    def __init__(self) -> None:
        self._items: dict[str, TokenRecord] = {}
        self._lock = asyncio.Lock()

    async def add(self, record: TokenRecord) -> None:
        async with self._lock:
            self._items[record.token_hash] = copy.copy(record)

    async def get(self, token_hash: str) -> TokenRecord | None:
        item = self._items.get(token_hash)
        return copy.copy(item) if item else None

    async def revoke_device(self, device_id: str) -> None:
        async with self._lock:
            for record in self._items.values():
                if record.device_id == device_id:
                    record.revoked = True


class MemoryPairingRepo:
    def __init__(self) -> None:
        self._codes: dict[str, PairingCode] = {}
        self._pairs: set[frozenset[str]] = set()
        self._lock = asyncio.Lock()

    async def add_code(self, code: PairingCode) -> None:
        async with self._lock:
            self._codes[code.code] = copy.copy(code)

    async def consume_code(self, code: str, now: datetime) -> PairingCode | None:
        async with self._lock:
            item = self._codes.get(code)
            if item is None or item.used or item.expires_at <= now:
                return None
            item.used = True
            return copy.copy(item)

    async def pair(self, a: str, b: str, now: datetime) -> None:
        async with self._lock:
            self._pairs.add(frozenset({a, b}))

    async def is_paired(self, a: str, b: str) -> bool:
        return a != b and frozenset({a, b}) in self._pairs

    async def peers(self, device_id: str) -> list[str]:
        return sorted(next(iter(p - {device_id})) for p in self._pairs if device_id in p)


class MemoryPreloadRepo:
    def __init__(self) -> None:
        self._items: dict[str, Preload] = {}
        self._lock = asyncio.Lock()

    async def add(self, preload: Preload) -> None:
        async with self._lock:
            if preload.preload_id in self._items:
                raise AlreadyExists(preload.preload_id)
            self._items[preload.preload_id] = copy.deepcopy(preload)

    async def get(self, preload_id: str) -> Preload | None:
        item = self._items.get(preload_id)
        return copy.deepcopy(item) if item else None

    async def update(self, preload_id: str, mutate: Callable[[Preload], None]) -> Preload:
        async with self._lock:
            item = self._items.get(preload_id)
            if item is None:
                raise NotFound(preload_id)
            working = copy.deepcopy(item)
            mutate(working)
            # Only commit when the mutation did not raise.
            self._items[preload_id] = working
            return copy.deepcopy(working)

    async def list_expired(self, now: datetime) -> list[Preload]:
        return [copy.deepcopy(p) for p in self._items.values() if p.expires_at <= now]

    async def remove(self, preload_id: str) -> None:
        async with self._lock:
            self._items.pop(preload_id, None)


class MemoryTransferRepo:
    def __init__(self) -> None:
        self._items: dict[str, Transfer] = {}
        self._grants: dict[str, DownloadGrant] = {}
        self._lock = asyncio.Lock()

    async def add(self, transfer: Transfer) -> Transfer:
        async with self._lock:
            if transfer.idempotency_key:
                for existing in self._items.values():
                    if (
                        existing.source_device_id == transfer.source_device_id
                        and existing.idempotency_key == transfer.idempotency_key
                    ):
                        return copy.copy(existing)
            self._items[transfer.transfer_id] = copy.copy(transfer)
            return copy.copy(transfer)

    async def get(self, transfer_id: str) -> Transfer | None:
        item = self._items.get(transfer_id)
        return copy.copy(item) if item else None

    async def find_by_idempotency(self, source_device_id: str, key: str) -> Transfer | None:
        for item in self._items.values():
            if item.source_device_id == source_device_id and item.idempotency_key == key:
                return copy.copy(item)
        return None

    async def update(self, transfer_id: str, mutate: Callable[[Transfer], Awaitable[None] | None]) -> Transfer:
        async with self._lock:
            item = self._items.get(transfer_id)
            if item is None:
                raise NotFound(transfer_id)
            working = copy.copy(item)
            result = mutate(working)
            if inspect.isawaitable(result):
                await result
            # Only commit when the mutation did not raise.
            self._items[transfer_id] = working
            return copy.copy(working)

    async def list_expired(self, now: datetime) -> list[Transfer]:
        return [copy.copy(t) for t in self._items.values() if t.expires_at <= now]

    async def list_held_for_target(self, target_device_id: str) -> list[Transfer]:
        return [
            copy.copy(t)
            for t in self._items.values()
            if t.held and t.target_device_id == target_device_id and t.state is TransferState.READY
        ]

    async def list_offered_for_target(self, target_device_id: str) -> list[Transfer]:
        return [
            copy.copy(t)
            for t in self._items.values()
            if t.target_device_id == target_device_id and t.state is TransferState.OFFERED
        ]

    async def add_grant(self, grant: DownloadGrant) -> None:
        async with self._lock:
            self._grants[grant.grant_hash] = copy.copy(grant)

    async def consume_grant(self, grant_hash: str, now: datetime) -> DownloadGrant | None:
        async with self._lock:
            grant = self._grants.get(grant_hash)
            if grant is None or grant.used or grant.expires_at <= now:
                return None
            grant.used = True
            return copy.copy(grant)


class MemoryPresenceStore:
    def __init__(self, clock: Clock) -> None:
        self._clock = clock
        self._expiry: dict[str, float] = {}

    async def touch(self, device_id: str, ttl_seconds: int) -> None:
        self._expiry[device_id] = self._clock() + ttl_seconds

    async def is_online(self, device_id: str) -> bool:
        return self._expiry.get(device_id, 0.0) > self._clock()

    async def ping(self) -> bool:
        return True


class LocalBlobStore:
    """Filesystem blobs. Keys are server UUIDs; partial writes are removed."""

    def __init__(self, root: str) -> None:
        self._root = Path(root)
        self._root.mkdir(parents=True, exist_ok=True)

    def _path(self, key: str) -> Path:
        if not key or "/" in key or "\\" in key or key.startswith("."):
            raise ValueError("invalid blob key")
        return self._root / key

    async def put_stream(self, key: str, chunks: AsyncIterator[bytes]) -> int:
        path = self._path(key)
        tmp = path.with_suffix(".part")
        written = 0
        # File I/O runs in a worker thread so the event loop never blocks on disk.
        fh = await asyncio.to_thread(tmp.open, "wb")
        try:
            try:
                async for chunk in chunks:
                    await asyncio.to_thread(fh.write, chunk)
                    written += len(chunk)
            finally:
                await asyncio.to_thread(fh.close)
            await asyncio.to_thread(os.replace, tmp, path)
        except BaseException:
            tmp.unlink(missing_ok=True)
            raise
        return written

    async def open_stream(self, key: str) -> AsyncIterator[bytes]:
        path = self._path(key)
        fh = await asyncio.to_thread(path.open, "rb")
        try:
            while chunk := await asyncio.to_thread(fh.read, 64 * 1024):
                yield chunk
        finally:
            await asyncio.to_thread(fh.close)

    async def delete(self, key: str) -> None:
        self._path(key).unlink(missing_ok=True)

    async def ping(self) -> bool:
        return self._root.is_dir() and os.access(self._root, os.W_OK)
