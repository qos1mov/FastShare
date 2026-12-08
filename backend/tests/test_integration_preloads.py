"""Integration: durable preload metadata in PostgreSQL and first-claim-wins under concurrency."""

from __future__ import annotations

import asyncio
import os
import uuid
from collections.abc import AsyncIterator, Callable
from datetime import UTC, datetime, timedelta

import pytest
import sqlalchemy as sa
from sqlalchemy.ext.asyncio import AsyncEngine, create_async_engine

from app.storage.base import AlreadyExists, NotFound, Preload, PreloadState
from app.storage.infra import PgPreloadRepo, metadata, preloads_t

pytestmark = pytest.mark.integration

NOW = datetime(2026, 1, 1, 12, 0, tzinfo=UTC)


class AlreadyClaimed(Exception):
    pass


@pytest.fixture
async def engine() -> AsyncIterator[AsyncEngine]:
    url = os.environ.get("FASTSHARE_TEST_DATABASE_URL", "")
    if not url:
        pytest.fail("FASTSHARE_TEST_DATABASE_URL must be set to run integration tests")
    eng = create_async_engine(url, pool_size=10)
    async with eng.begin() as conn:
        await conn.run_sync(metadata.drop_all)
        await conn.run_sync(metadata.create_all)
    yield eng
    await eng.dispose()


def _preload(recipients: list[str], expires_in: float = 60.0) -> Preload:
    return Preload(
        preload_id=str(uuid.uuid4()),
        source_device_id="src",
        mime_type="image/jpeg",
        preview_size=20_000,
        full_size=3_000_000,
        state=PreloadState.OPEN,
        created_at=NOW,
        expires_at=NOW + timedelta(seconds=expires_in),
        wrapped_keys={r: f"sealed-for-{r}" for r in recipients},
        recipients=list(recipients),
    )


def _claim_by(device_id: str) -> Callable[[Preload], None]:
    def mutate(p: Preload) -> None:
        if p.state is not PreloadState.OPEN:
            raise AlreadyClaimed(p.claimed_by)
        p.state = PreloadState.CLAIMED
        p.claimed_by = device_id
        p.wrapped_keys = {device_id: p.wrapped_keys[device_id]}

    return mutate


async def test_pg_preload_round_trip(engine: AsyncEngine) -> None:
    repo = PgPreloadRepo(engine)
    p = _preload(["b", "c"])
    await repo.add(p)
    got = await repo.get(p.preload_id)
    assert got == p
    assert got is not None and got.state is PreloadState.OPEN


async def test_pg_concurrent_claims_have_exactly_one_winner(engine: AsyncEngine) -> None:
    repo = PgPreloadRepo(engine)
    recipients = [f"d{i}" for i in range(8)]
    p = _preload(recipients)
    await repo.add(p)
    results = await asyncio.gather(
        *(repo.update(p.preload_id, _claim_by(r)) for r in recipients), return_exceptions=True
    )
    winners = [r for r in results if isinstance(r, Preload)]
    losers = [r for r in results if isinstance(r, AlreadyClaimed)]
    assert len(winners) == 1
    assert len(losers) == 7
    stored = await repo.get(p.preload_id)
    assert stored is not None
    assert stored.claimed_by == winners[0].claimed_by
    assert list(stored.wrapped_keys) == [stored.claimed_by]
    assert stored.recipients == recipients


async def test_pg_raising_mutation_writes_nothing(engine: AsyncEngine) -> None:
    repo = PgPreloadRepo(engine)
    p = _preload(["b"])
    await repo.add(p)

    def boom(x: Preload) -> None:
        x.state = PreloadState.DISCARDED
        raise RuntimeError("mutation failed")

    with pytest.raises(RuntimeError):
        await repo.update(p.preload_id, boom)
    stored = await repo.get(p.preload_id)
    assert stored is not None and stored.state is PreloadState.OPEN


async def test_pg_expiry_remove_and_missing(engine: AsyncEngine) -> None:
    repo = PgPreloadRepo(engine)
    old, fresh = _preload(["b"], expires_in=-1), _preload(["b"], expires_in=60)
    await repo.add(old)
    await repo.add(fresh)
    assert [x.preload_id for x in await repo.list_expired(NOW)] == [old.preload_id]
    await repo.remove(old.preload_id)
    assert await repo.get(old.preload_id) is None
    with pytest.raises(NotFound):
        await repo.update("missing", _claim_by("b"))


async def test_pg_update_waits_for_a_claim_held_by_another_worker(engine: AsyncEngine) -> None:
    """Deterministic race: another worker holds the row lock and claims first.
    Without SELECT ... FOR UPDATE the second claim reads the stale OPEN row and
    overwrites the first claim; with it, it waits and is refused."""
    repo = PgPreloadRepo(engine)
    p = _preload(["b", "x"])
    await repo.add(p)
    other = create_async_engine(os.environ["FASTSHARE_TEST_DATABASE_URL"])
    row = preloads_t.c.preload_id == p.preload_id
    try:
        async with other.connect() as conn:
            tx = await conn.begin()
            await conn.execute(sa.select(preloads_t).where(row).with_for_update())
            task = asyncio.create_task(repo.update(p.preload_id, _claim_by("b")))
            await asyncio.sleep(0.3)
            assert not task.done()
            await conn.execute(
                preloads_t.update()
                .where(row)
                .values(state="claimed", claimed_by="x", wrapped_keys={"x": "sealed-for-x"})
            )
            await tx.commit()
        with pytest.raises(AlreadyClaimed):
            await task
    finally:
        await other.dispose()
    stored = await repo.get(p.preload_id)
    assert stored is not None
    assert stored.claimed_by == "x"
    assert list(stored.wrapped_keys) == ["x"]


async def test_pg_duplicate_id_is_refused_and_never_overwrites(engine: AsyncEngine) -> None:
    repo = PgPreloadRepo(engine)
    first = _preload(["b"])
    await repo.add(first)
    clash = _preload(["evil"])
    clash.preload_id = first.preload_id
    with pytest.raises(AlreadyExists):
        await repo.add(clash)
    stored = await repo.get(first.preload_id)
    assert stored is not None
    assert stored.recipients == ["b"]
    assert stored.wrapped_keys == {"b": "sealed-for-b"}
