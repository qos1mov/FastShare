"""Transfers: creation bound to a paired target, streamed upload with checks,
single-use download grants and a server-side state machine."""

from __future__ import annotations

import hashlib
import logging
import uuid
from collections.abc import AsyncIterator
from datetime import datetime, timedelta
from typing import Annotated

from fastapi import APIRouter, Header, HTTPException, Request, status
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field

from app.container import Container
from app.deps import AuthContext, AuthDep, ContainerDep
from app.domain.transfer_state import IllegalTransition, TransferState, transition
from app.media import SNIFF_BYTES, detect_image_mime, mime_matches
from app.security import hash_token, is_sha256_hex, new_token, sanitize_display_name
from app.storage.base import DownloadGrant, NotFound, Transfer

log = logging.getLogger("fastshare.transfers")

router = APIRouter(prefix="/api/v1/transfers", tags=["transfers"])


class CreateTransferRequest(BaseModel):
    target_device_id: str = Field(min_length=1, max_length=64)
    filename: str = Field(min_length=1, max_length=255)
    mime_type: str = Field(min_length=3, max_length=64)
    size_bytes: int = Field(gt=0)
    sha256: str = Field(min_length=64, max_length=64)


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
            return _view(existing)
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
    )
    return _view(await container.transfers.add(transfer))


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
    except BaseException:
        await _delete_blob(container, blob_key)
        try:
            await _set_state(container, transfer_id, TransferState.FAILED)
        except HTTPException:
            pass
        raise

    def mark_ready(x: Transfer) -> None:
        x.state = transition(x.state, TransferState.READY)
        x.blob_key = blob_key
        x.received_size = received
        x.updated_at = container.now()

    try:
        await container.transfers.update(transfer_id, mark_ready)
    except IllegalTransition as exc:
        # Cancelled or expired while uploading: discard the bytes.
        await _delete_blob(container, blob_key)
        raise _conflict(exc) from exc
    return _view(await _set_state(container, transfer_id, TransferState.OFFERED))


@router.post("/{transfer_id}/accept", response_model=GrantResponse)
async def accept(transfer_id: str, auth: AuthDep, container: ContainerDep) -> GrantResponse:
    t = await _load_for(container, transfer_id, auth)
    if t.target_device_id != auth.device_id:
        raise _not_found()
    await _set_state(container, transfer_id, TransferState.ACCEPTED)
    grant = new_token()
    expires_at = min(
        container.now() + timedelta(seconds=container.settings.download_grant_ttl_seconds), t.expires_at
    )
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
    if t.state is not TransferState.ACCEPTED or not t.blob_key:
        raise HTTPException(status.HTTP_409_CONFLICT, f"download not allowed in state {t.state.value}")
    if not x_download_grant:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "download grant required")
    grant = await container.transfers.consume_grant(hash_token(x_download_grant), container.now())
    if grant is None or grant.transfer_id != transfer_id or grant.device_id != auth.device_id:
        raise HTTPException(status.HTTP_403_FORBIDDEN, "invalid, used or expired download grant")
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
