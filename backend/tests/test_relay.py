"""In-memory streaming relay: readers see chunks before the writer finishes."""

from __future__ import annotations

import asyncio

import pytest

from app.relay import PartBroken, Relay, RelayFull


async def test_reader_gets_chunks_before_the_upload_ends() -> None:
    relay = Relay(1024)
    part = relay.part("p/full", 6)
    got: list[bytes] = []

    async def read() -> None:
        async for chunk in part.read(1.0):
            got.append(chunk)

    reader = asyncio.create_task(read())
    await part.write(b"abc")
    for _ in range(20):
        if got:
            break
        await asyncio.sleep(0.01)
    # The first chunk arrived while the part is still open.
    assert got == [b"abc"]
    assert not part.done
    await part.write(b"def")
    await part.finish()
    await asyncio.wait_for(reader, 1.0)
    assert b"".join(got) == b"abcdef"


async def test_late_reader_gets_everything() -> None:
    relay = Relay(1024)
    part = relay.part("p/preview", 4)
    await part.write(b"ab")
    await part.write(b"cd")
    await part.finish()
    assert b"".join([c async for c in part.read(1.0)]) == b"abcd"


async def test_broken_part_stops_the_reader() -> None:
    relay = Relay(1024)
    part = relay.part("p/full", 10)
    await part.write(b"abc")
    await part.break_()
    with pytest.raises(PartBroken):
        async for _ in part.read(1.0):
            pass


async def test_short_part_is_broken_and_never_done() -> None:
    part = Relay(1024).part("p/full", 10)
    await part.write(b"abc")
    with pytest.raises(ValueError):
        await part.finish()
    assert part.broken and not part.done


async def test_oversized_write_is_refused() -> None:
    part = Relay(1024).part("p/full", 2)
    with pytest.raises(ValueError):
        await part.write(b"abc")


async def test_idle_reader_gives_up() -> None:
    part = Relay(1024).part("p/full", 4)
    with pytest.raises(PartBroken):
        async for _ in part.read(0.05):
            pass


async def test_budget_and_drop_prefix_free_bytes() -> None:
    relay = Relay(5)
    a = relay.part("x/full", 5)
    await a.write(b"abcd")
    b = relay.part("y/full", 5)
    with pytest.raises(RelayFull):
        await b.write(b"ef")
    assert relay.used_bytes == 4
    assert await relay.drop_prefix("x/") == 4
    assert relay.used_bytes == 0
    assert not relay.has("x/full")
    await b.write(b"ef")
    assert relay.used_bytes == 2
