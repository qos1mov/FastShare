"""Device identity, tokens, presence and pairing."""

from __future__ import annotations

import uuid
from datetime import datetime, timedelta
from typing import Annotated

from fastapi import APIRouter, HTTPException, Query, Request, Response, status
from pydantic import BaseModel, Field

from app.deps import AuthDep, ContainerDep
from app.security import hash_token, new_pairing_code, new_token, normalize_pairing_code
from app.storage.base import Device, PairingCode, TokenRecord

router = APIRouter(prefix="/api/v1/devices", tags=["devices"])


class RegisterRequest(BaseModel):
    name: str = Field(min_length=1, max_length=64)
    platform: str = Field(default="android", pattern=r"^[a-z]{2,16}$")
    app_version: str = Field(default="0.1.0", max_length=32)


class TokenResponse(BaseModel):
    device_id: str
    token: str
    expires_at: datetime


class HeartbeatResponse(BaseModel):
    online: bool


class PairingCodeResponse(BaseModel):
    code: str
    expires_at: datetime


class PairingClaimRequest(BaseModel):
    code: str = Field(min_length=6, max_length=16)


class PairingClaimResponse(BaseModel):
    peer_device_id: str


class PeerDevice(BaseModel):
    device_id: str
    name: str
    platform: str
    online: bool
    # Pinned by peers on first sight; null until the device publishes one.
    public_key: str | None = None
    # SHA-256 (hex) of the peer LAN TLS certificate, pinned by peers; null until published.
    tls_pin: str | None = None


class TlsPinRequest(BaseModel):
    # SHA-256 of the DER certificate the device serves on the LAN, lowercase hex.
    tls_pin: str = Field(pattern=r"^[0-9a-f]{64}$")


class PublicKeyRequest(BaseModel):
    # Tink HPKE (X25519) public keyset, base64url without padding, generated on the device.
    public_key: str = Field(min_length=16, max_length=1024, pattern=r"^[A-Za-z0-9_-]+$")


async def _issue_token(container: ContainerDep, device_id: str) -> TokenResponse:
    token = new_token()
    expires_at = container.now() + timedelta(seconds=container.settings.token_ttl_seconds)
    await container.tokens.add(TokenRecord(hash_token(token), device_id, expires_at))
    return TokenResponse(device_id=device_id, token=token, expires_at=expires_at)


@router.post("/register", response_model=TokenResponse, status_code=status.HTTP_201_CREATED)
async def register(body: RegisterRequest, request: Request, container: ContainerDep) -> TokenResponse:
    client_ip = request.client.host if request.client else "unknown"
    # The IP bucket is only charged when the global bucket allowed the call.
    wait = await container.register_global_limiter.acquire("global") or await container.register_ip_limiter.acquire(
        client_ip
    )
    if wait:
        raise HTTPException(
            status.HTTP_429_TOO_MANY_REQUESTS,
            "registration rate limit exceeded",
            headers={"Retry-After": str(wait)},
        )
    device = Device(
        device_id=str(uuid.uuid4()),
        name=body.name.strip(),
        platform=body.platform,
        app_version=body.app_version,
        created_at=container.now(),
    )
    await container.devices.add(device)
    return await _issue_token(container, device.device_id)


@router.post("/me/rotate", response_model=TokenResponse)
async def rotate(auth: AuthDep, container: ContainerDep) -> TokenResponse:
    # Every older token of this device stops working before the new one is issued.
    await container.tokens.revoke_device(auth.device_id)
    return await _issue_token(container, auth.device_id)


@router.post("/me/revoke", status_code=status.HTTP_204_NO_CONTENT)
async def revoke(auth: AuthDep, container: ContainerDep) -> Response:
    await container.tokens.revoke_device(auth.device_id)
    await container.devices.revoke(auth.device_id)
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post("/me/heartbeat", response_model=HeartbeatResponse)
async def heartbeat(auth: AuthDep, container: ContainerDep) -> HeartbeatResponse:
    await container.presence.touch(auth.device_id, container.settings.presence_ttl_seconds)
    return HeartbeatResponse(online=True)


@router.put(
    "/me/public-key",
    status_code=status.HTTP_204_NO_CONTENT,
    responses={409: {"description": "A different public key is already published"}},
)
async def publish_public_key(body: PublicKeyRequest, auth: AuthDep, container: ContainerDep) -> Response:
    """Publishes the device key used to wrap preload content keys. The first key wins, so a
    stolen token cannot swap the key that peers have pinned; a new key needs a new device."""
    if not await container.devices.set_public_key(auth.device_id, body.public_key):
        raise HTTPException(status.HTTP_409_CONFLICT, "a different public key is already published")
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post("/pairing/code", response_model=PairingCodeResponse, status_code=status.HTTP_201_CREATED)
async def create_pairing_code(auth: AuthDep, container: ContainerDep) -> PairingCodeResponse:
    settings = container.settings
    code = new_pairing_code(settings.pairing_code_length)
    expires_at = container.now() + timedelta(seconds=settings.pairing_code_ttl_seconds)
    await container.pairing.add_code(PairingCode(code, auth.device_id, expires_at))
    return PairingCodeResponse(code=code, expires_at=expires_at)


@router.put(
    "/me/tls-pin",
    status_code=status.HTTP_204_NO_CONTENT,
    response_class=Response,
    responses={409: {"description": "A different TLS pin is already published"}},
)
async def publish_tls_pin(body: TlsPinRequest, auth: AuthDep, container: ContainerDep) -> Response:
    """Publishes the SHA-256 of the certificate this device serves for direct LAN preloads.
    The first pin wins, like the public key, so a stolen token cannot redirect peers."""
    if not await container.devices.set_tls_pin(auth.device_id, body.tls_pin):
        raise HTTPException(status.HTTP_409_CONFLICT, "a different TLS pin is already published")
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@router.post("/pairing/claim", response_model=PairingClaimResponse)
async def claim_pairing_code(body: PairingClaimRequest, auth: AuthDep, container: ContainerDep) -> PairingClaimResponse:
    # Counted before the code is looked up: a wrong guess costs the same as a real claim.
    wait = await container.pairing_claim_limiter.acquire(auth.device_id)
    if wait:
        raise HTTPException(
            status.HTTP_429_TOO_MANY_REQUESTS,
            "pairing rate limit exceeded",
            headers={"Retry-After": str(wait)},
        )
    code = await container.pairing.consume_code(normalize_pairing_code(body.code), container.now())
    if code is None:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "pairing code not found or expired")
    if code.device_id == auth.device_id:
        raise HTTPException(status.HTTP_400_BAD_REQUEST, "cannot pair a device with itself")
    peer = await container.devices.get(code.device_id)
    if peer is None or peer.revoked:
        raise HTTPException(status.HTTP_404_NOT_FOUND, "pairing code not found or expired")
    await container.pairing.pair(auth.device_id, code.device_id, container.now())
    return PairingClaimResponse(peer_device_id=code.device_id)


@router.get("", response_model=list[PeerDevice])
async def list_paired_devices(
    auth: AuthDep,
    container: ContainerDep,
    limit: Annotated[int, Query(ge=1, le=200)] = 100,
    after: Annotated[str | None, Query(max_length=64)] = None,
) -> list[PeerDevice]:
    """Keyset page of paired devices ordered by device_id; pass the last id as `after` for the next page."""
    result: list[PeerDevice] = []
    for peer_id in await container.pairing.peers(auth.device_id):
        if after is not None and peer_id <= after:
            continue
        if len(result) >= limit:
            break
        peer = await container.devices.get(peer_id)
        if peer is None or peer.revoked:
            continue
        result.append(
            PeerDevice(
                device_id=peer.device_id,
                name=peer.name,
                platform=peer.platform,
                online=await container.presence.is_online(peer.device_id),
                public_key=peer.public_key,
                tls_pin=peer.tls_pin,
            )
        )
    return result
