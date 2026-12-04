"""Update metadata for the Android update checker."""

from __future__ import annotations

import logging
from urllib.parse import urlparse

from fastapi import APIRouter
from pydantic import BaseModel

from app.config import Settings
from app.deps import ContainerDep

log = logging.getLogger("fastshare.app")

router = APIRouter(prefix="/api/v1/app", tags=["app"])


class VersionInfo(BaseModel):
    latestVersionCode: int
    latestVersionName: str
    minSupportedVersionCode: int
    mandatory: bool
    notes: str
    apkUrl: str | None
    apkSha256: str | None
    signingCertSha256: str | None


def apk_url_allowed(url: str, settings: Settings) -> bool:
    parsed = urlparse(url)
    return parsed.scheme == "https" and (parsed.hostname or "") in settings.app_apk_allowed_hosts


@router.get("/version", response_model=VersionInfo)
async def version(container: ContainerDep) -> VersionInfo:
    s = container.settings
    apk_url: str | None = s.app_apk_url or None
    if apk_url is not None and not apk_url_allowed(apk_url, s):
        log.error("configured apk url is not on the allowlist; not serving it")
        apk_url = None
    return VersionInfo(
        latestVersionCode=s.app_latest_version_code,
        latestVersionName=s.app_latest_version_name,
        minSupportedVersionCode=s.app_min_supported_version_code,
        mandatory=s.app_update_mandatory,
        notes=s.app_update_notes,
        apkUrl=apk_url,
        apkSha256=s.app_apk_sha256 or None if apk_url else None,
        signingCertSha256=s.app_signing_cert_sha256 or None,
    )
