"""Storage records and interfaces.

Every backend (in-memory, PostgreSQL, Redis, S3) implements these Protocols, so
the API layer never depends on a concrete store.
"""

from __future__ import annotations

from collections.abc import AsyncIterator, Awaitable, Callable
from dataclasses import dataclass, field
from datetime import datetime
from enum import StrEnum
from typing import Protocol

from app.domain.transfer_state import TransferState


@dataclass
class Device:
    device_id: str
    name: str
    platform: str
    app_version: str
    created_at: datetime
    revoked: bool = False
    # Tink HPKE public keyset (base64url), generated on the device; null until published.
    public_key: str | None = None
    # SHA-256 (hex) of the device LAN TLS certificate; first pin wins, null until published.
    tls_pin: str | None = None


@dataclass
class TokenRecord:
    token_hash: str
    device_id: str
    expires_at: datetime
    revoked: bool = False


@dataclass
class PairingCode:
    code: str
    device_id: str
    expires_at: datetime
    used: bool = False


@dataclass
class Transfer:
    transfer_id: str
    source_device_id: str
    target_device_id: str
    display_name: str
    mime_type: str
    declared_size: int
    declared_sha256: str
    state: TransferState
    created_at: datetime
    expires_at: datetime
    idempotency_key: str | None = None
    blob_key: str | None = None
    received_size: int = 0
    updated_at: datetime | None = None
    held: bool = False
    hand_left_at: datetime | None = None


@dataclass
class DownloadGrant:
    grant_hash: str
    transfer_id: str
    device_id: str
    expires_at: datetime
    used: bool = False


@dataclass
class Pairing:
    device_a: str
    device_b: str
    created_at: datetime
    extra: dict[str, str] = field(default_factory=dict)


class DeviceRepo(Protocol):
    async def add(self, device: Device) -> None: ...
    async def get(self, device_id: str) -> Device | None: ...
    async def revoke(self, device_id: str) -> None: ...
    async def set_public_key(self, device_id: str, public_key: str) -> bool: ...
    async def set_tls_pin(self, device_id: str, tls_pin: str) -> bool: ...


class TokenRepo(Protocol):
    async def add(self, record: TokenRecord) -> None: ...
    async def get(self, token_hash: str) -> TokenRecord | None: ...
    async def revoke_device(self, device_id: str) -> None: ...


class PairingRepo(Protocol):
    async def add_code(self, code: PairingCode) -> None: ...
    async def consume_code(self, code: str, now: datetime) -> PairingCode | None: ...
    async def pair(self, a: str, b: str, now: datetime) -> None: ...
    async def is_paired(self, a: str, b: str) -> bool: ...
    async def peers(self, device_id: str) -> list[str]: ...


class TransferRepo(Protocol):
    async def add(self, transfer: Transfer) -> Transfer: ...
    async def get(self, transfer_id: str) -> Transfer | None: ...
    async def find_by_idempotency(self, source_device_id: str, key: str) -> Transfer | None: ...
    async def update(self, transfer_id: str, mutate: Callable[[Transfer], Awaitable[None] | None]) -> Transfer: ...
    async def list_expired(self, now: datetime) -> list[Transfer]: ...
    async def add_grant(self, grant: DownloadGrant) -> None: ...
    async def consume_grant(self, grant_hash: str, now: datetime) -> DownloadGrant | None: ...
    async def list_held_for_target(self, target_device_id: str) -> list[Transfer]: ...
    async def list_offered_for_target(self, target_device_id: str) -> list[Transfer]: ...


class PreloadState(StrEnum):
    OPEN = "open"
    CLAIMED = "claimed"
    COMPLETED = "completed"
    DISCARDED = "discarded"
    EXPIRED = "expired"


@dataclass
class Preload:
    """A speculative encrypted preload. The server never sees a usable key: each
    recipient's entry in wrapped_keys is sealed to that recipient's public key."""

    preload_id: str
    source_device_id: str
    mime_type: str
    preview_size: int
    full_size: int
    state: PreloadState
    created_at: datetime
    expires_at: datetime
    wrapped_keys: dict[str, str] = field(default_factory=dict)
    claimed_by: str | None = None
    # Fixed at creation: who may read, claim and be told to discard. wrapped_keys shrinks, this does not.
    recipients: list[str] = field(default_factory=list)


class PreloadRepo(Protocol):
    async def add(self, preload: Preload) -> None: ...
    async def get(self, preload_id: str) -> Preload | None: ...
    async def update(self, preload_id: str, mutate: Callable[[Preload], None]) -> Preload: ...
    async def list_expired(self, now: datetime) -> list[Preload]: ...
    async def remove(self, preload_id: str) -> None: ...


class PresenceStore(Protocol):
    async def touch(self, device_id: str, ttl_seconds: int) -> None: ...
    async def is_online(self, device_id: str) -> bool: ...
    async def ping(self) -> bool: ...


class BlobStore(Protocol):
    async def put_stream(self, key: str, chunks: AsyncIterator[bytes]) -> int: ...
    def open_stream(self, key: str) -> AsyncIterator[bytes]: ...
    async def delete(self, key: str) -> None: ...
    async def ping(self) -> bool: ...


class AlreadyExists(Exception):
    """A record with this id exists already; it is never overwritten."""


class NotFound(Exception):
    pass
