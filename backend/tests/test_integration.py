"""Integration tests for the durable stores (PostgreSQL + Redis).

Run with:
    FASTSHARE_TEST_DATABASE_URL=postgresql+asyncpg://fastshare@127.0.0.1:55440/fastshare \
    FASTSHARE_TEST_REDIS_URL=redis://127.0.0.1:56390/0 \
    pytest -m integration

The default `pytest -q` run excludes this marker (see pyproject.toml). When the
marker is selected and the URLs are missing, the tests fail loudly instead of
being skipped, so a misconfigured CI job cannot pass silently.
"""

from __future__ import annotations

import asyncio
import os
import uuid
from collections.abc import AsyncIterator
from dataclasses import replace
from datetime import UTC, datetime, timedelta
from pathlib import Path
from typing import Any

import pytest
from fastapi.testclient import TestClient
from sqlalchemy.ext.asyncio import AsyncEngine, create_async_engine

from app.config import Profile, Settings
from app.container import build_container
from app.domain.transfer_state import IllegalTransition, TransferState, transition
from app.main import create_app
from app.storage.base import DownloadGrant, Transfer
from app.storage.infra import PgPairingRepo, PgTransferRepo, RedisPresenceStore, metadata
from tests.conftest import PNG, sha256

pytestmark = pytest.mark.integration


def _env(name: str) -> str:
    value = os.environ.get(name, "")
    if not value:
        pytest.fail(f"{name} must be set to run integration tests")
    return value


async def _reset_schema(url: str) -> None:
    engine = create_async_engine(url)
    async with engine.begin() as conn:
        await conn.run_sync(metadata.drop_all)
        await conn.run_sync(metadata.create_all)
    await engine.dispose()


@pytest.fixture
async def engine() -> AsyncIterator[AsyncEngine]:
    url = _env("FASTSHARE_TEST_DATABASE_URL")
    await _reset_schema(url)
    eng = create_async_engine(url)
    yield eng
    await eng.dispose()


def _transfer(state: TransferState = TransferState.OFFERED, key: str | None = None) -> Transfer:
    now = datetime.now(UTC)
    return Transfer(
        str(uuid.uuid4()),
        "dev-a",
        "dev-b",
        "x.png",
        "image/png",
        10,
        "0" * 64,
        state,
        now,
        now + timedelta(minutes=5),
        idempotency_key=key,
    )


def _to(target: TransferState) -> Any:
    def mutate(t: Transfer) -> None:
        t.state = transition(t.state, target)

    return mutate


async def test_idempotency_key_returns_same_row(engine: AsyncEngine) -> None:
    repo = PgTransferRepo(engine)
    first = await repo.add(_transfer(key="k-1"))
    second = await repo.add(replace(first, transfer_id=str(uuid.uuid4())))
    assert second.transfer_id == first.transfer_id


async def test_concurrent_accept_and_reject_one_winner(engine: AsyncEngine) -> None:
    repo = PgTransferRepo(engine)
    t = await repo.add(_transfer())
    for _ in range(5):
        fresh = await repo.add(_transfer())
        results = await asyncio.gather(
            repo.update(fresh.transfer_id, _to(TransferState.ACCEPTED)),
            repo.update(fresh.transfer_id, _to(TransferState.REJECTED)),
            return_exceptions=True,
        )
        winners = [r for r in results if isinstance(r, Transfer)]
        losers = [r for r in results if isinstance(r, IllegalTransition)]
        assert len(winners) == 1 and len(losers) == 1
        final = await repo.get(fresh.transfer_id)
        assert final is not None and final.state is winners[0].state
    assert (await repo.get(t.transfer_id)) is not None


async def test_download_grant_single_use_and_expiry(engine: AsyncEngine) -> None:
    repo = PgTransferRepo(engine)
    t = await repo.add(_transfer())
    now = datetime.now(UTC)
    await repo.add_grant(DownloadGrant("g" * 64, t.transfer_id, "dev-b", now + timedelta(minutes=1)))
    assert await repo.consume_grant("g" * 64, now) is not None
    assert await repo.consume_grant("g" * 64, now) is None
    await repo.add_grant(DownloadGrant("h" * 64, t.transfer_id, "dev-b", now + timedelta(seconds=1)))
    assert await repo.consume_grant("h" * 64, now + timedelta(seconds=1)) is None


async def test_list_expired(engine: AsyncEngine) -> None:
    repo = PgTransferRepo(engine)
    t = await repo.add(_transfer())
    assert await repo.list_expired(datetime.now(UTC)) == [] or all(
        x.transfer_id != t.transfer_id for x in await repo.list_expired(datetime.now(UTC))
    )
    expired = await repo.list_expired(datetime.now(UTC) + timedelta(minutes=10))
    assert t.transfer_id in [x.transfer_id for x in expired]


async def test_pairing_is_symmetric(engine: AsyncEngine) -> None:
    p = PgPairingRepo(engine)
    now = datetime.now(UTC)
    await p.pair("dev-b", "dev-a", now)
    await p.pair("dev-a", "dev-b", now)
    assert await p.is_paired("dev-a", "dev-b")
    assert await p.is_paired("dev-b", "dev-a")
    assert not await p.is_paired("dev-a", "dev-a")
    assert list(await p.peers("dev-a")) == ["dev-b"]


async def test_redis_presence_ttl() -> None:
    store = RedisPresenceStore(_env("FASTSHARE_TEST_REDIS_URL"))
    device = f"dev-{uuid.uuid4()}"
    try:
        assert await store.ping()
        assert not await store.is_online(device)
        await store.touch(device, 1)
        assert await store.is_online(device)
        await asyncio.sleep(1.5)
        assert not await store.is_online(device)
    finally:
        await store.close()


def test_api_lifecycle_on_postgres(tmp_path: Path) -> None:
    db = _env("FASTSHARE_TEST_DATABASE_URL")
    redis_url = _env("FASTSHARE_TEST_REDIS_URL")
    asyncio.run(_reset_schema(db))
    settings = Settings(
        profile=Profile.TEST,
        database_url=db,
        redis_url=redis_url,
        blob_local_dir=str(tmp_path / "blobs"),
        register_rate_per_ip_per_minute=1000,
        register_rate_global_per_minute=1000,
        transfer_rate_per_device_per_minute=1000,
    )
    app = create_app(settings, build_container(settings))
    with TestClient(app) as c:
        assert c.get("/readyz").status_code == 200
        a = c.post("/api/v1/devices/register", json={"name": "A"}).json()
        b = c.post("/api/v1/devices/register", json={"name": "B"}).json()
        ha = {"Authorization": f"Bearer {a['token']}"}
        hb = {"Authorization": f"Bearer {b['token']}"}
        code = c.post("/api/v1/devices/pairing/code", headers=hb).json()["code"]
        assert c.post("/api/v1/devices/pairing/claim", headers=ha, json={"code": code}).status_code == 200
        body = {
            "target_device_id": b["device_id"],
            "filename": "p.png",
            "mime_type": "image/png",
            "size_bytes": len(PNG),
            "sha256": sha256(PNG),
        }
        tid = c.post("/api/v1/transfers", headers=ha, json=body).json()["transfer_id"]
        assert c.put(f"/api/v1/transfers/{tid}/content", headers=ha, content=PNG).json()["state"] == "offered"
        grant = c.post(f"/api/v1/transfers/{tid}/accept", headers=hb).json()["grant"]
        dl = c.get(f"/api/v1/transfers/{tid}/content", headers={**hb, "X-Download-Grant": grant})
        assert dl.status_code == 200 and dl.content == PNG
        replay = c.get(f"/api/v1/transfers/{tid}/content", headers={**hb, "X-Download-Grant": grant})
        assert replay.status_code in (403, 409)
        done = c.post(f"/api/v1/transfers/{tid}/complete", headers=hb, json={"sha256": sha256(PNG)})
        assert done.json()["state"] == "completed"
        outsider = c.post("/api/v1/devices/register", json={"name": "X"}).json()
        hx = {"Authorization": f"Bearer {outsider['token']}"}
        assert c.get(f"/api/v1/transfers/{tid}", headers=hx).status_code == 404
