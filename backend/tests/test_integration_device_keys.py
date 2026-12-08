"""Integration: the first published device key wins in PostgreSQL too."""

from __future__ import annotations

import os
import uuid
from collections.abc import AsyncIterator
from datetime import UTC, datetime

import pytest
from sqlalchemy.ext.asyncio import AsyncEngine, create_async_engine

from app.storage.base import Device
from app.storage.infra import PgDeviceRepo, metadata

pytestmark = pytest.mark.integration

KEY_A = "CAESAhsdk1-Aa_" + "a" * 30
KEY_B = "CAESAhsdk1-Bb_" + "b" * 30


@pytest.fixture
async def engine() -> AsyncIterator[AsyncEngine]:
    url = os.environ.get("FASTSHARE_TEST_DATABASE_URL", "")
    if not url:
        pytest.fail("FASTSHARE_TEST_DATABASE_URL must be set to run integration tests")
    eng = create_async_engine(url)
    async with eng.begin() as conn:
        await conn.run_sync(metadata.drop_all)
        await conn.run_sync(metadata.create_all)
    yield eng
    await eng.dispose()


async def test_pg_public_key_first_wins(engine: AsyncEngine) -> None:
    repo = PgDeviceRepo(engine)
    device_id = str(uuid.uuid4())
    await repo.add(Device(device_id, "A", "android", "0.1.0", datetime.now(UTC)))
    assert await repo.set_public_key(device_id, KEY_A) is True
    assert await repo.set_public_key(device_id, KEY_A) is True
    assert await repo.set_public_key(device_id, KEY_B) is False
    stored = await repo.get(device_id)
    assert stored is not None
    assert stored.public_key == KEY_A


async def test_pg_public_key_unknown_device(engine: AsyncEngine) -> None:
    assert await PgDeviceRepo(engine).set_public_key("missing", KEY_A) is False
