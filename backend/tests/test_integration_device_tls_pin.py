"""Integration: the Postgres TLS pin update keeps the first pin."""

from __future__ import annotations

import asyncio
import os
import uuid
from datetime import UTC, datetime

import pytest
from sqlalchemy.ext.asyncio import create_async_engine

from app.storage.base import Device
from app.storage.infra import PgDeviceRepo

pytestmark = pytest.mark.integration


def test_pg_tls_pin_first_wins() -> None:
    url = os.environ["FASTSHARE_TEST_DATABASE_URL"]

    async def run() -> tuple[bool, bool, bool, bool, str | None]:
        engine = create_async_engine(url)
        try:
            repo = PgDeviceRepo(engine)
            did = uuid.uuid4().hex
            await repo.add(Device(did, "A", "android", "0.1", datetime.now(UTC)))
            first = await repo.set_tls_pin(did, "a" * 64)
            same = await repo.set_tls_pin(did, "a" * 64)
            other = await repo.set_tls_pin(did, "b" * 64)
            unknown = await repo.set_tls_pin(uuid.uuid4().hex, "a" * 64)
            got = await repo.get(did)
            return first, same, other, unknown, got.tls_pin if got else None
        finally:
            await engine.dispose()

    assert asyncio.run(run()) == (True, True, False, False, "a" * 64)
