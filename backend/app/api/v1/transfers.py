"""Transfers: creation bound to a paired target, streamed upload with checks,
single-use download grants and a server-side state machine."""

from __future__ import annotations

import hashlib
import logging
import uuid
from collections.abc import AsyncIterator
from datetime import datetime, timedelta
from typing import Annotated, Any

from fastapi import APIRouter, Depends, Header, HTTPException, Request, status
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field
from starlette.requests import ClientDisconnect

from app.container import Container
from app.deps import AuthContext, AuthDep, ContainerDep
from app.domain.transfer_state import IllegalTransition, TransferState, transition
from app.media import SNIFF_BYTES, detect_image_mime, mime_matches
from app.security import hash_token, is_sha256_hex, new_token, sanitize_display_name
from app.storage.base import DownloadGrant, NotFound, Transfer

log = logging.getLogger("fastshare.transfers")


async def _per_device_limit(auth: AuthDep, container: ContainerDep) -> None:
    """Per-device token bucket on every transfer route; a 429 carries Retry-After in seconds."""
    wait = await container.transfer_device_limiter.acquire(auth.device_id)
    if wait:
        raise HTTPException(
            status.HTTP_429_TOO_MANY_REQUESTS,
            "transfer rate limit exceeded",
            headers={"Retry-After": str(wait)},
        )


router = APIRouter(prefix="/api/v1/transfers", tags=["transfers"], dependencies=[Depends(_per_device_limit)])


class CreateTransferRequest(BaseModel):
    target_device_id: str = Field(min_length=1, max_length=64)
    filename: str = Field(min_length=1, max_length=255)
    mime_type: str = Field(min_length=3, max_length=64)
    size_bytes: int = Field(gt=0)
    sha256: str = Field(min_length=64, max_length=64)
    # Held transfers wait at READY for a correlated release gesture (cross-device drop).
    held: bool = False


class TransferView(BaseModel):
    transfer_id: str
    source_device_id: str
    target_device_id: str
    display_name: str
    mime_type: str
    size_bytes: int
    sha256: str
    state: TransferState
    created_at: datetime
    expires_at: datetime


class GrantResponse(BaseModel):
    transfer_id: str
    grant: str
    expires_at: datetime


class CompleteRequest(BaseModel):
    sha256: str = Field(min_length=64, max_length=64)


def _view(t: Transfer) -> TransferView:
    return TransferView(
        transfer_id=t.transfer_id,
        source_device_id=t.source_device_id,
        target_device_id=t.target_device_id,
        display_name=t.display_name,
        mime_type=t.mime_type,
        size_bytes=t.declared_size,
        sha256=t.declared_sha256,
        state=t.state,
        created_at=t.created_at,
        expires_at=t.expires_at,
    )


def _not_found() -> HTTPException:
    return HTTPException(status.HTTP_404_NOT_FOUND, "transfer not found")


def _conflict(exc: IllegalTransition) -> HTTPException:
    return HTTPException(status.HTTP_409_CONFLICT, str(exc))


async def _delete_blob(container: Container, key: str | None) -> None:
    if not key:
        return
    try:
        await container.blobs.delete(key)
    except Exception:
        # The cleanup task retries; a failed delete must not hide the real outcome.
        log.exception("blob delete failed", extra={"transfer_id": key})


async def _set_state(container: Container, transfer_id: str, target: TransferState) -> Transfer:
    def mutate(t: Transfer) -> None:
        t.state = transition(t.state, target)
        t.updated_at = container.now()

    try:
        return await container.transfers.update(transfer_id, mutate)
    except NotFound as exc:
        raise _not_found() from exc
    except IllegalTransition as exc:
        raise _conflict(exc) from exc


async def _load_for(container: Container, transfer_id: str, auth: AuthContext) -> Transfer:
    """Load a transfer the caller participates in, enforcing expiry on every access."""
    t = await container.transfers.get(transfer_id)
    if t is None or auth.device_id not in (t.source_device_id, t.target_device_id):
        # Non-participants cannot distinguish "missing" from "not yours".
        raise _not_found()
    if not t.state.is_terminal and t.expires_at <= container.now():
        try:
            t = await _set_state(container, transfer_id, TransferState.EXPIRED)
        except HTTPException:
            t = await container.transfers.get(transfer_id) or t
        await _delete_blob(container, t.blob_key)
    return t


@router.post("", response_model=TransferView, status_code=status.HTTP_201_CREATED)
async def create_transfer(
    body: CreateTransferRequest,
    auth: AuthDep,
    container: ContainerDep,
    idempotency_key: Annotated[str | None, Header(max_length=128)] = None,
) -> TransferView:
    settings = container.settings
    if idempotency_key:
        existing = await container.transfers.find_by_idempotency(auth.device_id, idempotency_key)
        if existing is not None:
            return _view(_replay(existing, body))
    if body.target_device_id == auth.device_id:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "cannot send to yourself")
    if not await container.pairing.is_paired(auth.device_id, body.target_device_id):
        # Unpaired and unknown targets look the same.
        raise HTTPException(status.HTTP_404_NOT_FOUND, "target device not found")
    if body.mime_type not in settings.allowed_mime_types:
        raise HTTPException(status.HTTP_415_UNSUPPORTED_MEDIA_TYPE, "unsupported image type")
    if body.size_bytes > settings.max_upload_bytes:
        raise HTTPException(status.HTTP_413_CONTENT_TOO_LARGE, "file too large")
    sha = body.sha256.lower()
    if not is_sha256_hex(sha):
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, "sha256 must be 64 hex characters")
    now = container.now()
    transfer = Transfer(
        transfer_id=str(uuid.uuid4()),
        source_device_id=auth.device_id,
        target_device_id=body.target_device_id,
        display_name=sanitize_display_name(body.filename),
        mime_type=body.mime_type,
        declared_size=body.size_bytes,
        declared_sha256=sha,
        state=TransferState.CREATED,
        created_at=now,
        expires_at=now + timedelta(seconds=settings.transfer_ttl_seconds),
        idempotency_key=idempotency_key,
        held=body.held,
    )
    stored = await container.transfers.add(transfer)
    if stored.transfer_id != transfer.transfer_id:
        # A concurrent request with the same key won the insert.
        stored = _replay(stored, body)
    return _view(stored)


def _replay(existing: Transfer, body: CreateTransferRequest) -> Transfer:
    """Returns the stored transfer for a replayed Idempotency-Key, or 409 when the payload differs."""
    same = (
        existing.target_device_id == body.target_device_id
        and existing.mime_type == body.mime_type
        and existing.declared_size == body.size_bytes
        and existing.declared_sha256 == body.sha256.lower()
        and existing.held == body.held
        and existing.display_name == sanitize_display_name(body.filename)
    )
    if not same:
        raise HTTPException(status.HTTP_409_CONFLICT, "Idempotency-Key reused with a different request")
    return existing


class IncomingList(BaseModel):
    items: list[TransferView]


@router.get("/incoming", response_model=IncomingList)
async def list_incoming(auth: AuthDep, container: ContainerDep) -> IncomingList:
    """Offers waiting for this receiver, oldest first, so a reconnecting app misses none."""
    now = container.now()
    items = [x for x in await container.transfers.list_offered_for_target(auth.device_id) if x.expires_at > now]
    items.sort(key=lambda x: x.created_at)
    return IncomingList(items=[_view(x) for x in items])


async def _notify_offer(request: Request, t: Transfer) -> None:
    """Best effort push to a connected receiver; /incoming covers an offline one."""
    hub: Any = getattr(request.app.state, "hub", None)
    if hub is None:
        return
    await hub.send(
        t.target_device_id,
        {
            "type": "transfer_offer",
            "transfer_id": t.transfer_id,
            "source_device_id": t.source_device_id,
            "display_name": t.display_name,
            "mime_type": t.mime_type,
            "size_bytes": t.declared_size,
        },
    )


async def _notify_incoming(request: Request, t: Transfer, window_seconds: float) -> None:
    """Best effort: the receiver becomes the receiving side while the window is open."""
    hub: Any = getattr(request.app.state, "hub", None)
    if hub is None:
        return
    await hub.send(
        t.target_device_id,
        {
            "type": "transfer_incoming",
            "transfer_id": t.transfer_id,
            "source_device_id": t.source_device_id,
            "window_seconds": window_seconds,
        },
    )


@router.get("/{transfer_id}", response_model=TransferView)
async def get_transfer(transfer_id: str, auth: AuthDep, container: ContainerDep) -> TransferView:
    return _view(await _load_for(container, transfer_id, auth))


@router.put("/{transfer_id}/content", response_model=TransferView)
async def upload_content(transfer_id: str, request: Request, auth: AuthDep, container: ContainerDep) -> TransferView:
    t = await _load_for(container, transfer_id, auth)
    if t.source_device_id != auth.device_id:
        raise _not_found()
    if t.state is not TransferState.CREATED:
        raise HTTPException(status.HTTP_409_CONFLICT, f"upload not allowed in state {t.state.value}")
    await _set_state(container, transfer_id, TransferState.UPLOADING)

    limit = min(t.declared_size, container.settings.max_upload_bytes)
    digest = hashlib.sha256()
    received = 0
    head = b""
    sniffed = False

    def check_head() -> None:
        if not mime_matches(t.mime_type, detect_image_mime(head)):
            raise HTTPException(status.HTTP_415_UNSUPPORTED_MEDIA_TYPE, "file content does not match declared type")

    async def chunks() -> AsyncIterator[bytes]:
        nonlocal received, head, sniffed
        async for chunk in request.stream():
            if not chunk:
                continue
            received += len(chunk)
            if received > limit:
                raise HTTPException(status.HTTP_413_CONTENT_TOO_LARGE, "upload exceeds declared or maximum size")
            digest.update(chunk)
            if not sniffed:
                head = (head + chunk)[:SNIFF_BYTES]
                if len(head) >= SNIFF_BYTES:
                    check_head()
                    sniffed = True
            yield chunk
        if not sniffed:
            check_head()

    blob_key = uuid.uuid4().hex
    try:
        await container.blobs.put_stream(blob_key, chunks())
        if received != t.declared_size:
            raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, "size does not match declared size")
        if digest.hexdigest() != t.declared_sha256:
            raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, "sha256 mismatch")
    except BaseException as exc:
        await _delete_blob(container, blob_key)
        try:
            await _set_state(container, transfer_id, TransferState.FAILED)
        except HTTPException:
            pass
        if isinstance(exc, ClientDisconnect):
            raise HTTPException(status.HTTP_400_BAD_REQUEST, "upload interrupted") from exc
        raise

    def mark_ready(x: Transfer) -> None:
        x.state = transition(x.state, TransferState.READY)
        x.blob_key = blob_key
        x.received_size = received
        x.updated_at = container.now()
        if x.held and x.hand_left_at is not None:
            # The hand left before the upload finished: the window opens once the photo is ready (audit B-6).
            x.hand_left_at = x.updated_at

    try:
        readied = await container.transfers.update(transfer_id, mark_ready)
    except IllegalTransition as exc:
        # Cancelled or expired while uploading: discard the bytes.
        await _delete_blob(container, blob_key)
        raise _conflict(exc) from exc
    if readied.held:
        # Not offered yet: the receiver's release gesture claims it through /release.
        return _view(readied)
    offered = await _set_state(container, transfer_id, TransferState.OFFERED)
    await _notify_offer(request, offered)
    return _view(offered)


class ReleaseResponse(BaseModel):
    transfer: TransferView
    grant: str
    expires_at: datetime


@router.post("/release", response_model=ReleaseResponse)
async def release(request: Request, auth: AuthDep, container: ContainerDep) -> ReleaseResponse:
    """The receiver's release gesture. It claims the newest held transfer bound to this
    receiver whose source hand left the frame inside the correlation window. The receiver
    comes from the session; a release that matches nothing, or loses a race, gets 404."""
    now = container.now()
    window = timedelta(seconds=container.settings.gesture_correlation_window_seconds)

    def in_window(x: Transfer) -> bool:
        return x.hand_left_at is not None and now - window <= x.hand_left_at <= now and x.expires_at > now

    candidates = [x for x in await container.transfers.list_held_for_target(auth.device_id) if in_window(x)]
    candidates.sort(key=lambda x: x.hand_left_at or now, reverse=True)
    for candidate in candidates:
        if not await container.pairing.is_paired(candidate.source_device_id, auth.device_id):
            continue

        def claim(x: Transfer) -> None:
            if not (
                x.held and x.target_device_id == auth.device_id and x.state is TransferState.READY and in_window(x)
            ):
                raise IllegalTransition(x.state, TransferState.ACCEPTED)
            x.state = transition(transition(x.state, TransferState.OFFERED), TransferState.ACCEPTED)
            x.updated_at = now

        try:
            claimed = await container.transfers.update(candidate.transfer_id, claim)
        except (NotFound, IllegalTransition):
            continue
        grant = new_token()
        expires_at = min(now + timedelta(seconds=container.settings.download_grant_ttl_seconds), claimed.expires_at)
        await container.transfers.add_grant(
            DownloadGrant(hash_token(grant), claimed.transfer_id, auth.device_id, expires_at)
        )
        hub = getattr(request.app.state, "hub", None)
        if hub is not None:
            await hub.send(
                claimed.source_device_id,
                {"type": "transfer_released", "transfer_id": claimed.transfer_id, "target_device_id": auth.device_id},
            )
        return ReleaseResponse(transfer=_view(claimed), grant=grant, expires_at=expires_at)
    raise HTTPException(status.HTTP_404_NOT_FOUND, "no held transfer to release")


@router.post("/{transfer_id}/hand-left", response_model=TransferView)
async def hand_left(transfer_id: str, request: Request, auth: AuthDep, container: ContainerDep) -> TransferView:
    """The source's hand carrying a held photo left the frame: this opens the window."""
    t = await _load_for(container, transfer_id, auth)
    if t.source_device_id != auth.device_id or not t.held:
        raise _not_found()
    allowed = {TransferState.CREATED, TransferState.UPLOADING, TransferState.READY}

    def mark(x: Transfer) -> None:
        if x.state not in allowed:
            raise IllegalTransition(x.state, x.state)
        x.hand_left_at = container.now()
        x.updated_at = x.hand_left_at

    try:
        updated = await container.transfers.update(transfer_id, mark)
    except NotFound as exc:
        raise _not_found() from exc
    except IllegalTransition as exc:
        raise HTTPException(status.HTTP_409_CONFLICT, f"hand-left not allowed in state {exc.current.value}") from exc
    await _notify_incoming(request, updated, container.settings.gesture_correlation_window_seconds)
    return _view(updated)


@router.post("/{transfer_id}/accept", response_model=GrantResponse)
async def accept(transfer_id: str, auth: AuthDep, container: ContainerDep) -> GrantResponse:
    t = await _load_for(container, transfer_id, auth)
    if t.target_device_id != auth.device_id:
        raise _not_found()
    if t.state is not TransferState.DOWNLOADING:
        await _set_state(container, transfer_id, TransferState.ACCEPTED)
    # In DOWNLOADING an interrupted stream is retried with a fresh single-use grant (audit B-7).
    grant = new_token()
    expires_at = min(container.now() + timedelta(seconds=container.settings.download_grant_ttl_seconds), t.expires_at)
    await container.transfers.add_grant(DownloadGrant(hash_token(grant), transfer_id, auth.device_id, expires_at))
    return GrantResponse(transfer_id=transfer_id, grant=grant, expires_at=expires_at)


@router.post("/{transfer_id}/reject", response_model=TransferView)
async def reject(transfer_id: str, auth: AuthDep, container: ContainerDep) -> TransferView:
    t = await _load_for(container, transfer_id, auth)
    if t.target_device_id != auth.device_id:
        raise _not_found()
    updated = await _set_state(container, transfer_id, TransferState.REJECTED)
    await _delete_blob(container, updated.blob_key)
    return _view(updated)


@router.post("/{transfer_id}/cancel", response_model=TransferView)
async def cancel(transfer_id: str, auth: AuthDep, container: ContainerDep) -> TransferView:
    t = await _load_for(container, transfer_id, auth)
    if t.source_device_id != auth.device_id:
        raise _not_found()
    updated = await _set_state(container, transfer_id, TransferState.CANCELLED)
    await _delete_blob(container, updated.blob_key)
    return _view(updated)


@router.get("/{transfer_id}/content")
async def download(
    transfer_id: str,
    auth: AuthDep,
    container: ContainerDep,
    x_download_grant: Annotated[str | None, Header(max_length=256)] = None,
) -> StreamingResponse:
    t = await _load_for(container, transfer_id, auth)
    if t.target_device_id != auth.device_id:
        raise _not_found()
    if t.state not in (TransferState.ACCEPTED, TransferState.DOWNLOADING) or not t.blob_key:
        raise HTTPException(status.HTTP_409_CONFLICT, f"download not allowed in state {t.state.value}")
    if not x_download_grant:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "download grant required")
    grant = await container.transfers.consume_grant(hash_token(x_download_grant), container.now())
    if grant is None or grant.transfer_id != transfer_id or grant.device_id != auth.device_id:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "invalid, used or expired download grant")
    if t.state is TransferState.ACCEPTED:
        await _set_state(container, transfer_id, TransferState.DOWNLOADING)
    return StreamingResponse(
        container.blobs.open_stream(t.blob_key),
        media_type=t.mime_type,
        headers={
            "Content-Length": str(t.received_size),
            "X-Content-SHA256": t.declared_sha256,
            "Cache-Control": "no-store",
            "X-Content-Type-Options": "nosniff",
        },
    )


@router.post("/{transfer_id}/complete", response_model=TransferView)
async def complete(transfer_id: str, body: CompleteRequest, auth: AuthDep, container: ContainerDep) -> TransferView:
    t = await _load_for(container, transfer_id, auth)
    if t.target_device_id != auth.device_id:
        raise _not_found()
    target = TransferState.COMPLETED if body.sha256.lower() == t.declared_sha256 else TransferState.FAILED
    updated = await _set_state(container, transfer_id, target)
    await _delete_blob(container, updated.blob_key)
    if target is TransferState.FAILED:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, "receiver checksum mismatch")
    return _view(updated)
