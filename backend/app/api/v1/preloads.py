"""Hand Mode speculative preloads.

A source pushes one ciphertext to every online paired device before it knows
where the photo will land. Each recipient's content key arrives already sealed
to that recipient's public key, so the server never holds a usable key. The
first recipient to claim wins and alone gets its wrapped key back; every other
recipient is told to discard at once. Preloads live in process memory only and
expire after preload_ttl_seconds.
"""

from __future__ import annotations

from datetime import datetime, timedelta
from typing import Annotated, Any, Literal

from fastapi import APIRouter, Depends, HTTPException, Request, Response, status
from fastapi.responses import StreamingResponse
from pydantic import BaseModel, Field
from starlette.requests import ClientDisconnect

from app.api.v1.transfers import _per_device_limit
from app.container import Container
from app.deps import AuthDep, ContainerDep
from app.relay import RelayFull
from app.storage.base import AlreadyExists, NotFound, Preload, PreloadState

router = APIRouter(prefix="/api/v1/preloads", tags=["preloads"], dependencies=[Depends(_per_device_limit)])

PartName = Literal["preview", "full"]
WrappedKey = Annotated[str, Field(min_length=16, max_length=2048, pattern=r"^[A-Za-z0-9_-]+={0,2}$")]


class PreloadCreate(BaseModel):
    # Chosen by the source: the key wrap context binds this id, so it must exist before sealing.
    preload_id: str = Field(pattern=r"^[0-9a-f]{32}$")
    mime_type: str = Field(pattern=r"^image/[a-z0-9.+-]{1,40}$")
    preview_size: int = Field(gt=0)
    full_size: int = Field(gt=0)
    wrapped_keys: dict[str, WrappedKey] = Field(min_length=1)


class PreloadCreated(BaseModel):
    preload_id: str
    recipients: list[str]
    expires_at: datetime


class PreloadClaimed(BaseModel):
    preload_id: str
    source_device_id: str
    wrapped_key: str


class PreloadResult(BaseModel):
    saved: bool


class _Lost(Exception):
    """The preload was claimed by someone else, closed or expired."""


def _key(preload_id: str, part: str) -> str:
    return f"{preload_id}/{part}"


async def _send(request: Request, device_id: str, message: dict[str, Any]) -> None:
    """Best effort push; receivers also purge on their own TTL."""
    hub: Any = getattr(request.app.state, "hub", None)
    if hub is not None:
        await hub.send(device_id, message)


async def _load(container: Container, preload_id: str) -> Preload:
    p = await container.preloads.get(preload_id)
    if p is None or p.expires_at <= container.now():
        raise HTTPException(status.HTTP_404_NOT_FOUND, "preload not found")
    return p


def _not_found() -> HTTPException:
    # Non-participants see the same answer as a missing preload.
    return HTTPException(status.HTTP_404_NOT_FOUND, "preload not found")


@router.post("", status_code=status.HTTP_201_CREATED, response_model=PreloadCreated)
async def create_preload(
    body: PreloadCreate, request: Request, auth: AuthDep, container: ContainerDep
) -> PreloadCreated:
    s = container.settings
    if len(body.wrapped_keys) > s.preload_max_recipients:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, "too many recipients")
    if max(body.full_size, body.preview_size) > s.max_upload_bytes:
        raise HTTPException(status.HTTP_413_CONTENT_TOO_LARGE, "preload exceeds the maximum size")
    for device_id in body.wrapped_keys:
        if not await container.pairing.is_paired(auth.device_id, device_id):
            raise HTTPException(status.HTTP_404_NOT_FOUND, "recipient not found")
        device = await container.devices.get(device_id)
        if device is None or device.revoked or not device.public_key:
            raise HTTPException(status.HTTP_409_CONFLICT, "recipient has no public key")
    now = container.now()
    p = Preload(
        preload_id=body.preload_id,
        source_device_id=auth.device_id,
        mime_type=body.mime_type,
        preview_size=body.preview_size,
        full_size=body.full_size,
        state=PreloadState.OPEN,
        created_at=now,
        expires_at=now + timedelta(seconds=s.preload_ttl_seconds),
        wrapped_keys=dict(body.wrapped_keys),
        recipients=sorted(body.wrapped_keys),
    )
    try:
        await container.preloads.add(p)
    except AlreadyExists as e:
        raise HTTPException(status.HTTP_409_CONFLICT, "preload id already used") from e
    recipients = list(p.recipients)
    for device_id in recipients:
        await _send(
            request,
            device_id,
            {
                "type": "preload_offer",
                "preload_id": p.preload_id,
                "source_device_id": p.source_device_id,
                "mime_type": p.mime_type,
                "preview_size": p.preview_size,
                "full_size": p.full_size,
                "expires_at": p.expires_at.isoformat(),
            },
        )
    return PreloadCreated(preload_id=p.preload_id, recipients=recipients, expires_at=p.expires_at)


@router.put("/{preload_id}/parts/{part}", status_code=status.HTTP_204_NO_CONTENT)
async def upload_part(
    preload_id: str, part: PartName, request: Request, auth: AuthDep, container: ContainerDep
) -> Response:
    p = await _load(container, preload_id)
    if p.source_device_id != auth.device_id:
        raise _not_found()
    if p.state is not PreloadState.OPEN:
        raise HTTPException(status.HTTP_409_CONFLICT, "preload is closed")
    declared = p.preview_size if part == "preview" else p.full_size
    stream = container.relay.part(_key(preload_id, part), declared)
    if stream.writing or stream.done or stream.broken:
        raise HTTPException(status.HTTP_409_CONFLICT, "part already uploaded")
    stream.writing = True
    finished = False
    try:
        async for chunk in request.stream():
            if chunk:
                await stream.write(chunk)
        await stream.finish()
        finished = True
    except RelayFull as exc:
        raise HTTPException(status.HTTP_503_SERVICE_UNAVAILABLE, "relay is full") from exc
    except ValueError as exc:
        raise HTTPException(status.HTTP_422_UNPROCESSABLE_CONTENT, str(exc)) from exc
    except ClientDisconnect as exc:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "upload interrupted") from exc
    finally:
        if not finished:
            # Readers stop at once instead of waiting for bytes that will never come.
            await stream.break_()
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.get("/{preload_id}/parts/{part}")
async def download_part(preload_id: str, part: PartName, auth: AuthDep, container: ContainerDep) -> StreamingResponse:
    p = await _load(container, preload_id)
    if auth.device_id not in p.recipients:
        raise _not_found()
    if p.state in (PreloadState.DISCARDED, PreloadState.COMPLETED):
        raise HTTPException(status.HTTP_410_GONE, "preload is closed")
    declared = p.preview_size if part == "preview" else p.full_size
    stream = container.relay.part(_key(preload_id, part), declared)
    # Chunks already written come at once, later ones as the source sends them.
    # A broken part aborts the response, so the receiver sees a short body and never decrypts it.
    return StreamingResponse(
        stream.read(container.settings.preload_read_idle_seconds),
        media_type="application/octet-stream",
        headers={"Content-Length": str(declared)},
    )


@router.post("/{preload_id}/claim", response_model=PreloadClaimed)
async def claim_preload(preload_id: str, request: Request, auth: AuthDep, container: ContainerDep) -> PreloadClaimed:
    p = await _load(container, preload_id)
    if auth.device_id not in p.recipients:
        raise _not_found()
    me = auth.device_id

    def take(item: Preload) -> None:
        if item.state is PreloadState.CLAIMED and item.claimed_by == me:
            return  # a retried claim by the winner gets the same answer
        # Time is read under the row lock: a claim that waited for another worker must not
        # win a preload that expired meanwhile.
        if item.state is not PreloadState.OPEN or item.expires_at <= container.now():
            raise _Lost
        item.state = PreloadState.CLAIMED
        item.claimed_by = me
        # Only the winner's wrapped key survives the claim.
        item.wrapped_keys = {me: item.wrapped_keys[me]}

    try:
        won = await container.preloads.update(preload_id, take)
    except NotFound as exc:
        raise _not_found() from exc
    except _Lost as exc:
        raise HTTPException(status.HTTP_409_CONFLICT, "preload already claimed or closed") from exc
    for device_id in [d for d in p.recipients if d != me]:
        await _send(request, device_id, {"type": "preload_discard", "preload_id": preload_id, "reason": "claimed"})
    await _send(request, p.source_device_id, {"type": "preload_claimed", "preload_id": preload_id, "device_id": me})
    return PreloadClaimed(
        preload_id=preload_id, source_device_id=won.source_device_id, wrapped_key=won.wrapped_keys[me]
    )


@router.post("/{preload_id}/discard", status_code=status.HTTP_204_NO_CONTENT)
async def discard_preload(preload_id: str, request: Request, auth: AuthDep, container: ContainerDep) -> Response:
    p = await _load(container, preload_id)
    if p.source_device_id != auth.device_id:
        raise _not_found()

    def close(item: Preload) -> None:
        if item.state in (PreloadState.OPEN, PreloadState.CLAIMED):
            item.state = PreloadState.DISCARDED
            item.wrapped_keys = {}

    before = p.state
    updated = await container.preloads.update(preload_id, close)
    if before is not updated.state:
        await container.relay.drop_prefix(f"{preload_id}/")
        for device_id in p.recipients:
            await _send(request, device_id, {"type": "preload_discard", "preload_id": preload_id, "reason": "released"})
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post("/{preload_id}/result", status_code=status.HTTP_204_NO_CONTENT)
async def report_result(
    preload_id: str, body: PreloadResult, request: Request, auth: AuthDep, container: ContainerDep
) -> Response:
    """The winner says whether the photo decrypted, verified and saved; a failure sends it back to the source."""
    p = await _load(container, preload_id)
    if p.claimed_by != auth.device_id:
        raise _not_found()

    def settle(item: Preload) -> None:
        if item.state is not PreloadState.CLAIMED:
            raise _Lost
        item.state = PreloadState.COMPLETED if body.saved else PreloadState.DISCARDED
        item.wrapped_keys = {}

    try:
        await container.preloads.update(preload_id, settle)
    except _Lost as exc:
        raise HTTPException(status.HTTP_409_CONFLICT, "preload is not claimed") from exc
    await container.relay.drop_prefix(f"{preload_id}/")
    kind = "preload_saved" if body.saved else "preload_failed"
    await _send(request, p.source_device_id, {"type": kind, "preload_id": preload_id, "device_id": auth.device_id})
    return Response(status_code=status.HTTP_204_NO_CONTENT)
