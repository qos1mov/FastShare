"""FastAPI dependencies: the container and the authenticated device."""

from __future__ import annotations

from dataclasses import dataclass
from typing import Annotated

from fastapi import Depends, Header, HTTPException, Request, status

from app.container import Container
from app.security import hash_token


def get_container(request: Request) -> Container:
    container: Container = request.app.state.container
    return container


ContainerDep = Annotated[Container, Depends(get_container)]


@dataclass(frozen=True)
class AuthContext:
    device_id: str
    token_hash: str


def _unauthorized() -> HTTPException:
    return HTTPException(
        status_code=status.HTTP_401_UNAUTHORIZED,
        detail="invalid or expired token",
        headers={"WWW-Authenticate": "Bearer"},
    )


def parse_bearer(authorization: str | None) -> str | None:
    if not authorization:
        return None
    scheme, _, value = authorization.partition(" ")
    if scheme.lower() != "bearer" or not value.strip():
        return None
    return value.strip()


async def authenticate_token(container: Container, token: str | None) -> AuthContext | None:
    if not token or len(token) > 256:
        return None
    token_hash = hash_token(token)
    record = await container.tokens.get(token_hash)
    if record is None or record.revoked or record.expires_at <= container.now():
        return None
    device = await container.devices.get(record.device_id)
    if device is None or device.revoked:
        return None
    return AuthContext(device_id=record.device_id, token_hash=token_hash)


async def require_device(
    container: ContainerDep,
    authorization: Annotated[str | None, Header()] = None,
) -> AuthContext:
    auth = await authenticate_token(container, parse_bearer(authorization))
    if auth is None:
        raise _unauthorized()
    return auth


AuthDep = Annotated[AuthContext, Depends(require_device)]
