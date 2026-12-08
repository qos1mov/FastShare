"""FastShare backend: device identity, pairing, transfers and signaling."""

from __future__ import annotations

import asyncio
import inspect
import logging
from collections.abc import AsyncIterator, Awaitable, Callable
from contextlib import asynccontextmanager

from fastapi import FastAPI, Request, Response
from fastapi.middleware.cors import CORSMiddleware
from fastapi.responses import JSONResponse

from app.api.v1 import app_version, devices, preloads, transfers, ws
from app.cleanup import cleanup_loop
from app.config import Profile, Settings, get_settings
from app.container import Container, build_container
from app.logging_config import configure_logging

log = logging.getLogger("fastshare")

API_VERSION = "1.0.0"

# Sent on every HTTP response: token-bearing JSON is never cached by a proxy or sniffed as another type.
_SECURITY_HEADERS = {
    "X-Content-Type-Options": "nosniff",
    "Cache-Control": "no-store",
    "Referrer-Policy": "no-referrer",
}


def create_app(settings: Settings | None = None, container: Container | None = None) -> FastAPI:
    settings = settings or get_settings()
    if settings.profile is not Profile.TEST:
        configure_logging(settings.debug)
    resolved = container or build_container(settings)

    @asynccontextmanager
    async def lifespan(app: FastAPI) -> AsyncIterator[None]:
        stop = asyncio.Event()
        task = asyncio.create_task(cleanup_loop(resolved, stop))
        log.info("startup", extra={"path": settings.profile.value})
        try:
            yield
        finally:
            stop.set()
            try:
                await asyncio.wait_for(task, timeout=10)
            except TimeoutError:
                task.cancel()
            for close in resolved.closers:
                try:
                    result = close()
                    if inspect.isawaitable(result):
                        await result
                except Exception:
                    log.exception("shutdown close failed")
            log.info("shutdown complete")

    is_prod = settings.profile is Profile.PROD
    app = FastAPI(
        title="FastShare API",
        version=API_VERSION,
        lifespan=lifespan,
        docs_url=None if is_prod else "/docs",
        redoc_url=None,
        openapi_url=None if is_prod else "/openapi.json",
    )
    app.state.container = resolved
    app.state.hub = ws.ConnectionHub()

    @app.middleware("http")
    async def security_headers(request: Request, call_next: Callable[[Request], Awaitable[Response]]) -> Response:
        response = await call_next(request)
        for name, value in _SECURITY_HEADERS.items():
            response.headers.setdefault(name, value)
        return response

    if settings.cors_origins:
        # Bearer tokens are sent in headers, never cookies, so credentials stay off.
        app.add_middleware(
            CORSMiddleware,
            allow_origins=list(settings.cors_origins),
            allow_credentials=False,
            allow_methods=["GET", "POST", "PUT"],
            allow_headers=["Authorization", "Content-Type", "Idempotency-Key", "X-Download-Grant"],
        )

    app.include_router(devices.router)
    app.include_router(transfers.router)
    app.include_router(preloads.router)
    app.include_router(app_version.router)
    app.include_router(ws.router)

    @app.get("/healthz", tags=["health"])
    async def healthz() -> dict[str, str]:
        return {"status": "ok"}

    @app.get("/readyz", tags=["health"])
    async def readyz() -> JSONResponse:
        checks: dict[str, bool] = {}

        async def run(name: str, probe: object) -> None:
            try:
                result = probe() if callable(probe) else probe
                if inspect.isawaitable(result):
                    result = await result
                checks[name] = bool(result)
            except Exception:
                log.exception("readiness probe failed", extra={"path": name})
                checks[name] = False

        await run("blob_store", resolved.blobs.ping)
        await run("presence", resolved.presence.ping)
        if resolved.db_ping is not None:
            await run("database", resolved.db_ping)
        ok = all(checks.values())
        return JSONResponse({"status": "ok" if ok else "unavailable", "checks": checks}, status_code=200 if ok else 503)

    return app


app = create_app()
