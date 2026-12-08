"""In-memory streaming relay for preload ciphertext.

The source writes a part while receivers read it: a reader gets every chunk
written so far, then waits for the next one, so a download starts before the
upload ends. Bytes are ciphertext only and never touch disk. The relay lives in
one process (single uvicorn worker); every part is dropped when its preload is
claimed and finished, discarded or expired.
"""

from __future__ import annotations

import asyncio
from collections.abc import AsyncIterator


class RelayFull(Exception):
    """The relay holds its byte budget; the caller answers 503."""


class PartBroken(Exception):
    """The writer failed or the part was dropped before it finished."""


class PartStream:
    def __init__(self, relay: Relay, declared: int) -> None:
        self._relay = relay
        self.declared = declared
        self.chunks: list[bytes] = []
        self.size = 0
        self.done = False
        self.broken = False
        self.writing = False
        self._cond = asyncio.Condition()

    async def write(self, chunk: bytes) -> None:
        if self.size + len(chunk) > self.declared:
            raise ValueError("part exceeds its declared size")
        self._relay.reserve(len(chunk))
        async with self._cond:
            self.chunks.append(chunk)
            self.size += len(chunk)
            self._cond.notify_all()

    async def finish(self) -> None:
        async with self._cond:
            if self.size != self.declared:
                self.broken = True
                self._cond.notify_all()
                raise ValueError("part shorter than its declared size")
            self.done = True
            self._cond.notify_all()

    async def break_(self) -> None:
        async with self._cond:
            self.broken = True
            self._cond.notify_all()

    async def read(self, idle_seconds: float) -> AsyncIterator[bytes]:
        index = 0
        while True:
            async with self._cond:
                while index >= len(self.chunks) and not self.done and not self.broken:
                    try:
                        await asyncio.wait_for(self._cond.wait(), timeout=idle_seconds)
                    except TimeoutError as exc:
                        raise PartBroken("no progress") from exc
                if self.broken:
                    raise PartBroken("part broken")
                pending = self.chunks[index:]
                index = len(self.chunks)
                finished = self.done
            for chunk in pending:
                yield chunk
            if finished and index >= len(self.chunks):
                return


class Relay:
    def __init__(self, max_bytes: int) -> None:
        self._max = max_bytes
        self._used = 0
        self._parts: dict[str, PartStream] = {}

    @property
    def used_bytes(self) -> int:
        return self._used

    def reserve(self, n: int) -> None:
        if self._used + n > self._max:
            raise RelayFull
        self._used += n

    def part(self, key: str, declared: int) -> PartStream:
        """The part for key, created on first use by the writer or an early reader."""
        stream = self._parts.get(key)
        if stream is None:
            stream = PartStream(self, declared)
            self._parts[key] = stream
        return stream

    def has(self, key: str) -> bool:
        return key in self._parts

    async def drop_prefix(self, prefix: str) -> int:
        """Drops every part whose key starts with prefix; returns bytes freed."""
        freed = 0
        for key in [k for k in self._parts if k.startswith(prefix)]:
            stream = self._parts.pop(key)
            freed += stream.size
            await stream.break_()
            stream.chunks.clear()
        self._used -= freed
        return freed
