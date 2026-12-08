"""Expiry and blob cleanup. Failed deletes are logged and retried next pass."""

from __future__ import annotations

import asyncio
import logging

from app.container import Container
from app.domain.transfer_state import IllegalTransition, TransferState, transition
from app.storage.base import NotFound, Transfer

log = logging.getLogger("fastshare.cleanup")


async def cleanup_once(container: Container) -> int:
    """Expire overdue transfers and delete their blobs. Returns blobs deleted."""
    deleted = 0
    for item in await container.transfers.list_expired(container.now()):

        def expire(t: Transfer) -> None:
            if not t.state.is_terminal:
                t.state = transition(t.state, TransferState.EXPIRED)
                t.updated_at = container.now()

        try:
            updated = await container.transfers.update(item.transfer_id, expire)
        except (NotFound, IllegalTransition):
            continue
        if not updated.blob_key:
            continue
        try:
            await container.blobs.delete(updated.blob_key)
        except Exception:
            log.exception("blob delete failed; will retry", extra={"transfer_id": item.transfer_id})
            continue

        def forget_blob(t: Transfer) -> None:
            t.blob_key = None

        await container.transfers.update(item.transfer_id, forget_blob)
        deleted += 1
    return deleted


async def cleanup_loop(container: Container, stop: asyncio.Event) -> None:
    interval = container.settings.cleanup_interval_seconds
    while not stop.is_set():
        try:
            await cleanup_once(container)
            await purge_preloads(container)
        except Exception:
            log.exception("cleanup pass failed")
        try:
            await asyncio.wait_for(stop.wait(), timeout=interval)
        except TimeoutError:
            pass


async def purge_preloads(container: Container) -> int:
    """Forget expired preloads and drop their ciphertext from the relay. Returns preloads purged."""
    purged = 0
    for item in await container.preloads.list_expired(container.now()):
        await container.relay.drop_prefix(f"{item.preload_id}/")
        await container.preloads.remove(item.preload_id)
        purged += 1
    return purged
