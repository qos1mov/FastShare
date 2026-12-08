"""Durable stores for the prod profile and the integration tests.

- PostgreSQL through SQLAlchemy 2 async + asyncpg. Every transfer state change
  runs in one transaction holding a row lock (SELECT ... FOR UPDATE), so
  concurrent accept and reject cannot both win. Single-use pairing codes and
  download grants are consumed with one conditional UPDATE ... RETURNING.
- Redis for presence (TTL keys).
- S3-compatible object storage for blobs (boto3 calls run in a worker thread).
"""

from __future__ import annotations

import asyncio
import inspect
import logging
import tempfile
import time
from collections.abc import AsyncIterator, Awaitable, Callable
from dataclasses import fields
from datetime import datetime
from typing import TYPE_CHECKING, Any

import sqlalchemy as sa
from sqlalchemy.dialects.postgresql import insert as pg_insert
from sqlalchemy.ext.asyncio import AsyncEngine, create_async_engine

from app.config import BlobBackend, Settings
from app.domain.transfer_state import TransferState
from app.ratelimit import TokenBucketLimiter
from app.relay import Relay
from app.storage.base import (
    AlreadyExists,
    Device,
    DownloadGrant,
    NotFound,
    PairingCode,
    Preload,
    PreloadState,
    TokenRecord,
    Transfer,
)
from app.storage.memory import LocalBlobStore, MemoryPresenceStore

if TYPE_CHECKING:
    from app.container import Container

log = logging.getLogger("fastshare.storage")

metadata = sa.MetaData()

TZ = sa.DateTime(timezone=True)

devices_t = sa.Table(
    "devices",
    metadata,
    sa.Column("device_id", sa.String(64), primary_key=True),
    sa.Column("name", sa.String(64), nullable=False),
    sa.Column("platform", sa.String(32), nullable=False),
    sa.Column("app_version", sa.String(32), nullable=False),
    sa.Column("created_at", TZ, nullable=False),
    sa.Column("revoked", sa.Boolean, nullable=False, server_default=sa.false()),
    sa.Column("public_key", sa.String(1024), nullable=True),
    sa.Column("tls_pin", sa.String(64), nullable=True),
)

tokens_t = sa.Table(
    "device_tokens",
    metadata,
    sa.Column("token_hash", sa.String(64), primary_key=True),
    sa.Column(
        "device_id", sa.String(64), sa.ForeignKey("devices.device_id", ondelete="CASCADE"), nullable=False, index=True
    ),
    sa.Column("expires_at", TZ, nullable=False),
    sa.Column("revoked", sa.Boolean, nullable=False, server_default=sa.false()),
)

pairing_codes_t = sa.Table(
    "pairing_codes",
    metadata,
    sa.Column("code", sa.String(16), primary_key=True),
    sa.Column("device_id", sa.String(64), nullable=False),
    sa.Column("expires_at", TZ, nullable=False),
    sa.Column("used", sa.Boolean, nullable=False, server_default=sa.false()),
)

pairings_t = sa.Table(
    "pairings",
    metadata,
    sa.Column("device_a", sa.String(64), primary_key=True),
    sa.Column("device_b", sa.String(64), primary_key=True),
    sa.Column("created_at", TZ, nullable=False),
    sa.CheckConstraint("device_a < device_b", name="pairings_ordered"),
)

transfers_t = sa.Table(
    "transfers",
    metadata,
    sa.Column("transfer_id", sa.String(64), primary_key=True),
    sa.Column("source_device_id", sa.String(64), nullable=False, index=True),
    sa.Column("target_device_id", sa.String(64), nullable=False, index=True),
    sa.Column("display_name", sa.String(255), nullable=False),
    sa.Column("mime_type", sa.String(64), nullable=False),
    sa.Column("declared_size", sa.BigInteger, nullable=False),
    sa.Column("declared_sha256", sa.String(64), nullable=False),
    sa.Column("state", sa.String(16), nullable=False),
    sa.Column("created_at", TZ, nullable=False),
    sa.Column("expires_at", TZ, nullable=False, index=True),
    sa.Column("idempotency_key", sa.String(128), nullable=True),
    sa.Column("blob_key", sa.String(64), nullable=True),
    sa.Column("received_size", sa.BigInteger, nullable=False, server_default="0"),
    sa.Column("updated_at", TZ, nullable=True),
    sa.Column("held", sa.Boolean, nullable=False, server_default=sa.false()),
    sa.Column("hand_left_at", TZ, nullable=True),
    sa.UniqueConstraint("source_device_id", "idempotency_key", name="transfers_idempotency"),
)

preloads_t = sa.Table(
    "preloads",
    metadata,
    sa.Column("preload_id", sa.String(64), primary_key=True),
    sa.Column("source_device_id", sa.String(64), nullable=False, index=True),
    sa.Column("mime_type", sa.String(64), nullable=False),
    sa.Column("preview_size", sa.BigInteger, nullable=False),
    sa.Column("full_size", sa.BigInteger, nullable=False),
    sa.Column("state", sa.String(16), nullable=False),
    sa.Column("created_at", TZ, nullable=False),
    sa.Column("expires_at", TZ, nullable=False, index=True),
    # Each value is sealed to one recipient's public key; the server cannot open it.
    sa.Column("wrapped_keys", sa.JSON, nullable=False),
    sa.Column("claimed_by", sa.String(64), nullable=True),
    sa.Column("recipients", sa.JSON, nullable=False),
)

grants_t = sa.Table(
    "download_grants",
    metadata,
    sa.Column("grant_hash", sa.String(64), primary_key=True),
    sa.Column("transfer_id", sa.String(64), sa.ForeignKey("transfers.transfer_id", ondelete="CASCADE"), nullable=False),
    sa.Column("device_id", sa.String(64), nullable=False),
    sa.Column("expires_at", TZ, nullable=False),
    sa.Column("used", sa.Boolean, nullable=False, server_default=sa.false()),
)


def _build(cls: Any, row: Any) -> Any:
    names = {f.name for f in fields(cls)}
    return cls(**{k: v for k, v in dict(row._mapping).items() if k in names})


def _transfer(row: Any) -> Transfer:
    data = dict(row._mapping)
    data["state"] = TransferState(data["state"])
    return Transfer(**data)


def _transfer_values(t: Transfer) -> dict[str, Any]:
    values = {f.name: getattr(t, f.name) for f in fields(Transfer)}
    values["state"] = t.state.value
    return values


class PgDeviceRepo:
    def __init__(self, engine: AsyncEngine) -> None:
        self._engine = engine

    async def add(self, device: Device) -> None:
        async with self._engine.begin() as conn:
            await conn.execute(
                devices_t.insert().values(
                    device_id=device.device_id,
                    name=device.name,
                    platform=device.platform,
                    app_version=device.app_version,
                    created_at=device.created_at,
                    revoked=device.revoked,
                    public_key=device.public_key,
                )
            )

    async def get(self, device_id: str) -> Device | None:
        async with self._engine.connect() as conn:
            row = (await conn.execute(sa.select(devices_t).where(devices_t.c.device_id == device_id))).first()
        return _build(Device, row) if row else None

    async def revoke(self, device_id: str) -> None:
        async with self._engine.begin() as conn:
            await conn.execute(devices_t.update().where(devices_t.c.device_id == device_id).values(revoked=True))

    async def set_public_key(self, device_id: str, public_key: str) -> bool:
        """One conditional UPDATE: the first key wins, the same key again is a no-op."""
        stmt = (
            devices_t.update()
            .where(
                devices_t.c.device_id == device_id,
                sa.or_(devices_t.c.public_key.is_(None), devices_t.c.public_key == public_key),
            )
            .values(public_key=public_key)
            .returning(devices_t.c.device_id)
        )
        async with self._engine.begin() as conn:
            row = (await conn.execute(stmt)).first()
        return row is not None

    async def set_tls_pin(self, device_id: str, tls_pin: str) -> bool:
        """One conditional UPDATE: the first pin wins, the same pin again is a no-op."""
        stmt = (
            devices_t.update()
            .where(
                devices_t.c.device_id == device_id,
                sa.or_(devices_t.c.tls_pin.is_(None), devices_t.c.tls_pin == tls_pin),
            )
            .values(tls_pin=tls_pin)
            .returning(devices_t.c.device_id)
        )
        async with self._engine.begin() as conn:
            row = (await conn.execute(stmt)).first()
        return row is not None


class PgTokenRepo:
    def __init__(self, engine: AsyncEngine) -> None:
        self._engine = engine

    async def add(self, record: TokenRecord) -> None:
        async with self._engine.begin() as conn:
            await conn.execute(
                tokens_t.insert().values(
                    token_hash=record.token_hash,
                    device_id=record.device_id,
                    expires_at=record.expires_at,
                    revoked=record.revoked,
                )
            )

    async def get(self, token_hash: str) -> TokenRecord | None:
        async with self._engine.connect() as conn:
            row = (await conn.execute(sa.select(tokens_t).where(tokens_t.c.token_hash == token_hash))).first()
        return _build(TokenRecord, row) if row else None

    async def revoke_device(self, device_id: str) -> None:
        async with self._engine.begin() as conn:
            await conn.execute(tokens_t.update().where(tokens_t.c.device_id == device_id).values(revoked=True))


class PgPairingRepo:
    def __init__(self, engine: AsyncEngine) -> None:
        self._engine = engine

    async def add_code(self, code: PairingCode) -> None:
        async with self._engine.begin() as conn:
            await conn.execute(
                pairing_codes_t.insert().values(
                    code=code.code, device_id=code.device_id, expires_at=code.expires_at, used=code.used
                )
            )

    async def consume_code(self, code: str, now: datetime) -> PairingCode | None:
        stmt = (
            pairing_codes_t.update()
            .where(
                pairing_codes_t.c.code == code,
                pairing_codes_t.c.used.is_(False),
                pairing_codes_t.c.expires_at > now,
            )
            .values(used=True)
            .returning(pairing_codes_t)
        )
        async with self._engine.begin() as conn:
            row = (await conn.execute(stmt)).first()
        return _build(PairingCode, row) if row else None

    async def pair(self, a: str, b: str, now: datetime) -> None:
        lo, hi = sorted((a, b))
        stmt = pg_insert(pairings_t).values(device_a=lo, device_b=hi, created_at=now).on_conflict_do_nothing()
        async with self._engine.begin() as conn:
            await conn.execute(stmt)

    async def is_paired(self, a: str, b: str) -> bool:
        if a == b:
            return False
        lo, hi = sorted((a, b))
        stmt = sa.select(pairings_t.c.device_a).where(pairings_t.c.device_a == lo, pairings_t.c.device_b == hi)
        async with self._engine.connect() as conn:
            row = (await conn.execute(stmt)).first()
        return row is not None

    async def peers(self, device_id: str) -> list[str]:
        stmt = sa.select(pairings_t).where(
            sa.or_(pairings_t.c.device_a == device_id, pairings_t.c.device_b == device_id)
        )
        async with self._engine.connect() as conn:
            rows = (await conn.execute(stmt)).all()
        return sorted(r.device_b if r.device_a == device_id else r.device_a for r in rows)


class PgTransferRepo:
    def __init__(self, engine: AsyncEngine) -> None:
        self._engine = engine

    async def add(self, transfer: Transfer) -> Transfer:
        stmt = pg_insert(transfers_t).values(**_transfer_values(transfer))
        if transfer.idempotency_key:
            stmt = stmt.on_conflict_do_nothing(index_elements=["source_device_id", "idempotency_key"])
        async with self._engine.begin() as conn:
            row = (await conn.execute(stmt.returning(transfers_t))).first()
            if row is None:
                row = (
                    await conn.execute(
                        sa.select(transfers_t).where(
                            transfers_t.c.source_device_id == transfer.source_device_id,
                            transfers_t.c.idempotency_key == transfer.idempotency_key,
                        )
                    )
                ).first()
        if row is None:
            raise NotFound(transfer.transfer_id)
        return _transfer(row)

    async def get(self, transfer_id: str) -> Transfer | None:
        async with self._engine.connect() as conn:
            row = (await conn.execute(sa.select(transfers_t).where(transfers_t.c.transfer_id == transfer_id))).first()
        return _transfer(row) if row else None

    async def find_by_idempotency(self, source_device_id: str, key: str) -> Transfer | None:
        stmt = sa.select(transfers_t).where(
            transfers_t.c.source_device_id == source_device_id, transfers_t.c.idempotency_key == key
        )
        async with self._engine.connect() as conn:
            row = (await conn.execute(stmt)).first()
        return _transfer(row) if row else None

    async def update(self, transfer_id: str, mutate: Callable[[Transfer], Awaitable[None] | None]) -> Transfer:
        async with self._engine.begin() as conn:
            row = (
                await conn.execute(
                    sa.select(transfers_t).where(transfers_t.c.transfer_id == transfer_id).with_for_update()
                )
            ).first()
            if row is None:
                raise NotFound(transfer_id)
            working = _transfer(row)
            result = mutate(working)
            if inspect.isawaitable(result):
                await result
            # A raising mutation rolls the whole transaction back.
            values = _transfer_values(working)
            values.pop("transfer_id")
            await conn.execute(transfers_t.update().where(transfers_t.c.transfer_id == transfer_id).values(**values))
        return working

    async def list_expired(self, now: datetime) -> list[Transfer]:
        async with self._engine.connect() as conn:
            rows = (await conn.execute(sa.select(transfers_t).where(transfers_t.c.expires_at <= now))).all()
        return [_transfer(r) for r in rows]

    async def list_held_for_target(self, target_device_id: str) -> list[Transfer]:
        stmt = sa.select(transfers_t).where(
            transfers_t.c.held.is_(True),
            transfers_t.c.target_device_id == target_device_id,
            transfers_t.c.state == TransferState.READY.value,
        )
        async with self._engine.connect() as conn:
            rows = (await conn.execute(stmt)).all()
        return [_transfer(r) for r in rows]

    async def list_offered_for_target(self, target_device_id: str) -> list[Transfer]:
        stmt = sa.select(transfers_t).where(
            transfers_t.c.target_device_id == target_device_id,
            transfers_t.c.state == TransferState.OFFERED.value,
        )
        async with self._engine.connect() as conn:
            rows = (await conn.execute(stmt)).all()
        return [_transfer(r) for r in rows]

    async def add_grant(self, grant: DownloadGrant) -> None:
        async with self._engine.begin() as conn:
            await conn.execute(
                grants_t.insert().values(
                    grant_hash=grant.grant_hash,
                    transfer_id=grant.transfer_id,
                    device_id=grant.device_id,
                    expires_at=grant.expires_at,
                    used=grant.used,
                )
            )

    async def consume_grant(self, grant_hash: str, now: datetime) -> DownloadGrant | None:
        stmt = (
            grants_t.update()
            .where(grants_t.c.grant_hash == grant_hash, grants_t.c.used.is_(False), grants_t.c.expires_at > now)
            .values(used=True)
            .returning(grants_t)
        )
        async with self._engine.begin() as conn:
            row = (await conn.execute(stmt)).first()
        return _build(DownloadGrant, row) if row else None


class RedisPresenceStore:
    def __init__(self, url: str) -> None:
        import redis.asyncio as aioredis

        self._redis: Any = aioredis.from_url(url, decode_responses=True)

    @staticmethod
    def _key(device_id: str) -> str:
        return f"fastshare:presence:{device_id}"

    async def touch(self, device_id: str, ttl_seconds: int) -> None:
        await self._redis.set(self._key(device_id), "1", ex=ttl_seconds)

    async def is_online(self, device_id: str) -> bool:
        return bool(await self._redis.exists(self._key(device_id)))

    async def ping(self) -> bool:
        return bool(await self._redis.ping())

    async def close(self) -> None:
        await self._redis.aclose()


class S3BlobStore:
    """S3-compatible blobs. Uploads spool to disk past 8 MB, never fully into memory."""

    def __init__(self, bucket: str, endpoint_url: str, region: str) -> None:
        import boto3

        self._bucket = bucket
        self._client: Any = boto3.client("s3", endpoint_url=endpoint_url or None, region_name=region)

    async def put_stream(self, key: str, chunks: AsyncIterator[bytes]) -> int:
        written = 0
        with tempfile.SpooledTemporaryFile(max_size=8 * 1024 * 1024) as buf:
            async for chunk in chunks:
                buf.write(chunk)
                written += len(chunk)
            buf.seek(0)
            try:
                await asyncio.to_thread(self._client.upload_fileobj, buf, self._bucket, key)
            except BaseException:
                try:
                    await self.delete(key)
                except Exception:
                    log.exception("s3 cleanup after failed upload failed")
                raise
        return written

    async def open_stream(self, key: str) -> AsyncIterator[bytes]:
        obj = await asyncio.to_thread(self._client.get_object, Bucket=self._bucket, Key=key)
        body = obj["Body"]
        try:
            while chunk := await asyncio.to_thread(body.read, 64 * 1024):
                yield chunk
        finally:
            body.close()

    async def delete(self, key: str) -> None:
        await asyncio.to_thread(self._client.delete_object, Bucket=self._bucket, Key=key)

    async def ping(self) -> bool:
        try:
            await asyncio.to_thread(self._client.head_bucket, Bucket=self._bucket)
            return True
        except Exception:
            log.exception("s3 readiness check failed")
            return False


def _preload(row: Any) -> Preload:
    data = dict(row._mapping)
    data["state"] = PreloadState(data["state"])
    data["wrapped_keys"] = dict(data["wrapped_keys"])
    data["recipients"] = list(data["recipients"])
    return Preload(**data)


def _preload_values(p: Preload) -> dict[str, Any]:
    values = {f.name: getattr(p, f.name) for f in fields(Preload)}
    values["state"] = p.state.value
    return values


class PgPreloadRepo:
    """Durable preload metadata. update() locks the row (SELECT ... FOR UPDATE), so
    concurrent claims from any worker are serialised and only the first wins."""

    def __init__(self, engine: AsyncEngine) -> None:
        self._engine = engine

    async def add(self, preload: Preload) -> None:
        try:
            async with self._engine.begin() as conn:
                await conn.execute(preloads_t.insert().values(**_preload_values(preload)))
        except sa.exc.IntegrityError as e:
            raise AlreadyExists(preload.preload_id) from e

    async def get(self, preload_id: str) -> Preload | None:
        async with self._engine.connect() as conn:
            row = (await conn.execute(sa.select(preloads_t).where(preloads_t.c.preload_id == preload_id))).first()
        return _preload(row) if row else None

    async def update(self, preload_id: str, mutate: Callable[[Preload], None]) -> Preload:
        async with self._engine.begin() as conn:
            row = (
                await conn.execute(sa.select(preloads_t).where(preloads_t.c.preload_id == preload_id).with_for_update())
            ).first()
            if row is None:
                raise NotFound(preload_id)
            working = _preload(row)
            # A raising mutation rolls the whole transaction back.
            mutate(working)
            values = _preload_values(working)
            values.pop("preload_id")
            await conn.execute(preloads_t.update().where(preloads_t.c.preload_id == preload_id).values(**values))
        return working

    async def list_expired(self, now: datetime) -> list[Preload]:
        async with self._engine.connect() as conn:
            rows = (await conn.execute(sa.select(preloads_t).where(preloads_t.c.expires_at <= now))).all()
        return [_preload(r) for r in rows]

    async def remove(self, preload_id: str) -> None:
        async with self._engine.begin() as conn:
            await conn.execute(preloads_t.delete().where(preloads_t.c.preload_id == preload_id))


def build_infra_container(settings: Settings) -> Container:
    from app.container import Container

    engine = create_async_engine(settings.database_url, pool_pre_ping=True)
    closers: list[Callable[[], object]] = [engine.dispose]
    presence: Any
    if settings.redis_url:
        redis_presence = RedisPresenceStore(settings.redis_url)
        closers.append(redis_presence.close)
        presence = redis_presence
    else:
        presence = MemoryPresenceStore(time.monotonic)
    blobs: Any
    if settings.blob_backend is BlobBackend.S3:
        blobs = S3BlobStore(settings.s3_bucket, settings.s3_endpoint_url, settings.s3_region)
    else:
        blobs = LocalBlobStore(settings.blob_local_dir)

    async def db_ping() -> bool:
        async with engine.connect() as conn:
            await conn.execute(sa.text("SELECT 1"))
        return True

    return Container(
        settings=settings,
        devices=PgDeviceRepo(engine),
        tokens=PgTokenRepo(engine),
        pairing=PgPairingRepo(engine),
        transfers=PgTransferRepo(engine),
        presence=presence,
        blobs=blobs,
        register_ip_limiter=TokenBucketLimiter(settings.register_rate_per_ip_per_minute, time.monotonic),
        register_global_limiter=TokenBucketLimiter(settings.register_rate_global_per_minute, time.monotonic),
        transfer_device_limiter=TokenBucketLimiter(settings.transfer_rate_per_device_per_minute, time.monotonic),
        pairing_claim_limiter=TokenBucketLimiter(settings.pairing_claim_rate_per_device_per_minute, time.monotonic),
        preloads=PgPreloadRepo(engine),
        relay=Relay(settings.preload_relay_max_bytes),
        closers=closers,
        db_ping=db_ping,
    )
