"""Authenticated WebSocket signaling.

Rules:
- Auth by Authorization header, or by an `auth` first frame within
  `ws_auth_timeout_seconds`; otherwise the socket closes with 4401.
- Every frame is size-limited and validated against a discriminated union.
- The source device always comes from the session, never from the message.
- One session per device: a new session closes the old one with 4409.
"""

from __future__ import annotations

import asyncio
import logging
from typing import Annotated, Any, Literal

from fastapi import APIRouter, WebSocket, WebSocketDisconnect
from pydantic import BaseModel, Field, TypeAdapter, ValidationError

from app.container import Container
from app.deps import AuthContext, authenticate_token, parse_bearer
from app.domain.transfer_state import TransferState

log = logging.getLogger("fastshare.ws")

router = APIRouter()

CLOSE_UNAUTHORIZED = 4401
CLOSE_REPLACED = 4409
CLOSE_TOO_LARGE = 1009
CLOSE_IDLE = 4408


class AuthMessage(BaseModel):
    type: Literal["auth"]
    token: str = Field(min_length=1, max_length=256)


class PingMessage(BaseModel):
    type: Literal["ping"]


class TransferOfferMessage(BaseModel):
    type: Literal["transfer_offer"]
    transfer_id: str = Field(min_length=1, max_length=64)


ClientMessage = Annotated[PingMessage | TransferOfferMessage, Field(discriminator="type")]
_client_message: TypeAdapter[PingMessage | TransferOfferMessage] = TypeAdapter(ClientMessage)


class ConnectionHub:
    def __init__(self) -> None:
        self._sockets: dict[str, WebSocket] = {}
        self._lock = asyncio.Lock()

    async def register(self, device_id: str, ws: WebSocket) -> WebSocket | None:
        async with self._lock:
            old = self._sockets.get(device_id)
            self._sockets[device_id] = ws
            return old

    async def unregister(self, device_id: str, ws: WebSocket) -> None:
        async with self._lock:
            if self._sockets.get(device_id) is ws:
                del self._sockets[device_id]

    def is_connected(self, device_id: str) -> bool:
        return device_id in self._sockets

    async def send(self, device_id: str, payload: dict[str, Any]) -> bool:
        ws = self._sockets.get(device_id)
        if ws is None:
            return False
        try:
            await ws.send_json(payload)
            return True
        except Exception:
            log.exception("ws send failed", extra={"device_id": device_id})
            return False


async def _safe_close(ws: WebSocket, code: int) -> None:
    try:
        await ws.close(code=code)
    except Exception:
        log.debug("ws close after disconnect", exc_info=True)


async def _authenticate(ws: WebSocket, container: Container) -> AuthContext | None:
    header_token = parse_bearer(ws.headers.get("authorization"))
    if header_token is not None:
        return await authenticate_token(container, header_token)
    settings = container.settings
    try:
        raw = await asyncio.wait_for(ws.receive_text(), timeout=settings.ws_auth_timeout_seconds)
    except (TimeoutError, WebSocketDisconnect, RuntimeError, KeyError):
        return None
    if len(raw.encode("utf-8")) > settings.ws_max_message_bytes:
        return None
    try:
        message = AuthMessage.model_validate_json(raw)
    except ValidationError:
        return None
    return await authenticate_token(container, message.token)


async def _handle_offer(
    container: Container, hub: ConnectionHub, auth: AuthContext, msg: TransferOfferMessage
) -> dict[str, Any]:
    t = await container.transfers.get(msg.transfer_id)
    if t is None or t.source_device_id != auth.device_id or t.state is not TransferState.OFFERED:
        # Forged or stale offers are refused without revealing whether the transfer exists.
        return {"type": "error", "code": "offer_refused"}
    delivered = await hub.send(
        t.target_device_id,
        {
            "type": "transfer_offer",
            "transfer_id": t.transfer_id,
            "source_device_id": auth.device_id,
            "display_name": t.display_name,
            "mime_type": t.mime_type,
            "size_bytes": t.declared_size,
        },
    )
    return {"type": "offer_sent", "transfer_id": t.transfer_id, "delivered": delivered}


@router.websocket("/api/v1/ws")
async def websocket_endpoint(ws: WebSocket) -> None:
    container: Container = ws.app.state.container
    hub: ConnectionHub = ws.app.state.hub
    settings = container.settings
    await ws.accept()

    auth = await _authenticate(ws, container)
    if auth is None:
        await _safe_close(ws, CLOSE_UNAUTHORIZED)
        return

    old = await hub.register(auth.device_id, ws)
    if old is not None and old is not ws:
        await _safe_close(old, CLOSE_REPLACED)
    await container.presence.touch(auth.device_id, settings.presence_ttl_seconds)
    idle_limit = settings.ws_ping_interval_seconds + settings.ws_ping_timeout_seconds

    try:
        await ws.send_json({"type": "ready", "device_id": auth.device_id})
        while True:
            try:
                raw = await asyncio.wait_for(ws.receive_text(), timeout=idle_limit)
            except TimeoutError:
                await _safe_close(ws, CLOSE_IDLE)
                return
            if len(raw.encode("utf-8")) > settings.ws_max_message_bytes:
                await _safe_close(ws, CLOSE_TOO_LARGE)
                return
            try:
                message = _client_message.validate_json(raw)
            except ValidationError:
                await ws.send_json({"type": "error", "code": "invalid_message"})
                continue
            # Every valid frame proves the session is alive.
            await container.presence.touch(auth.device_id, settings.presence_ttl_seconds)
            if isinstance(message, PingMessage):
                await ws.send_json({"type": "pong"})
            else:
                await ws.send_json(await _handle_offer(container, hub, auth, message))
    except WebSocketDisconnect:
        pass
    except Exception:
        log.exception("ws session failed", extra={"device_id": auth.device_id})
        await _safe_close(ws, 1011)
    finally:
        await hub.unregister(auth.device_id, ws)
