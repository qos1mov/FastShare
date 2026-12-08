"""Builds the stores for a profile. The API reads them through FastAPI Depends."""

from __future__ import annotations

import time
from collections.abc import Callable
from dataclasses import dataclass, field
from datetime import UTC, datetime

from app.config import BlobBackend, Settings
from app.ratelimit import TokenBucketLimiter
from app.relay import Relay
from app.storage.base import (
    BlobStore,
    DeviceRepo,
    PairingRepo,
    PreloadRepo,
    PresenceStore,
    TokenRepo,
    TransferRepo,
)
from app.storage.memory import (
    LocalBlobStore,
    MemoryDeviceRepo,
    MemoryPairingRepo,
    MemoryPreloadRepo,
    MemoryPresenceStore,
    MemoryTokenRepo,
    MemoryTransferRepo,
)


def _utcnow() -> datetime:
    return datetime.now(UTC)


@dataclass
class Container:
    settings: Settings
    devices: DeviceRepo
    tokens: TokenRepo
    pairing: PairingRepo
    transfers: TransferRepo
    presence: PresenceStore
    blobs: BlobStore
    register_ip_limiter: TokenBucketLimiter
    register_global_limiter: TokenBucketLimiter
    transfer_device_limiter: TokenBucketLimiter
    pairing_claim_limiter: TokenBucketLimiter
    preloads: PreloadRepo
    relay: Relay
    now: Callable[[], datetime] = _utcnow
    monotonic: Callable[[], float] = time.monotonic
    closers: list[Callable[[], object]] = field(default_factory=list)
    db_ping: Callable[[], object] | None = None


def build_memory_container(
    settings: Settings,
    now: Callable[[], datetime] = _utcnow,
    monotonic: Callable[[], float] = time.monotonic,
) -> Container:
    if settings.blob_backend is not BlobBackend.LOCAL:
        raise ValueError("memory container requires the local blob backend")
    return Container(
        settings=settings,
        devices=MemoryDeviceRepo(),
        tokens=MemoryTokenRepo(),
        pairing=MemoryPairingRepo(),
        transfers=MemoryTransferRepo(),
        presence=MemoryPresenceStore(monotonic),
        blobs=LocalBlobStore(settings.blob_local_dir),
        register_ip_limiter=TokenBucketLimiter(settings.register_rate_per_ip_per_minute, monotonic),
        register_global_limiter=TokenBucketLimiter(settings.register_rate_global_per_minute, monotonic),
        transfer_device_limiter=TokenBucketLimiter(settings.transfer_rate_per_device_per_minute, monotonic),
        pairing_claim_limiter=TokenBucketLimiter(settings.pairing_claim_rate_per_device_per_minute, monotonic),
        preloads=MemoryPreloadRepo(),
        relay=Relay(settings.preload_relay_max_bytes),
        now=now,
        monotonic=monotonic,
    )


def build_container(settings: Settings) -> Container:
    if settings.uses_memory_stores:
        return build_memory_container(settings)
    # Imported lazily so the dev profile never needs asyncpg, redis or boto3 at import time.
    from app.storage.infra import build_infra_container

    return build_infra_container(settings)
