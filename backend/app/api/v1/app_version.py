"""Update metadata and the published APK for the Android update checker.

When a release directory is configured, a timer on the server drops each new signed
release there and writes ``latest.json``. That release is then the only supported
version: it is served as mandatory with ``minSupportedVersionCode`` equal to it, so an
older app cannot be used until it updates. The APK itself is served by this backend,
because the GitHub repository is private and phones cannot download its assets.
"""

from __future__ import annotations

import json
import logging
import re
from dataclasses import dataclass
from pathlib import Path
from urllib.parse import urlparse

from fastapi import APIRouter, HTTPException, status
from fastapi.responses import FileResponse
from pydantic import BaseModel

from app.config import Settings
from app.deps import ContainerDep

log = logging.getLogger("fastshare.app")

router = APIRouter(prefix="/api/v1/app", tags=["app"])

# Same rule as the Android UpdateVerifier: on github.com only this repo's releases.
RELEASES_PATH = "/qos1mov/FastShare/releases/"
APK_PATH = "api/v1/app/apk"
APK_MIME = "application/vnd.android.package-archive"

_HEX64 = re.compile(r"^[0-9a-f]{64}$")
_VERSION_NAME = re.compile(r"^\d+\.\d+\.\d+$")
_APK_FILE = re.compile(r"^[A-Za-z0-9][A-Za-z0-9._-]{0,120}\.apk$")


class VersionInfo(BaseModel):
    latestVersionCode: int
    latestVersionName: str
    minSupportedVersionCode: int
    mandatory: bool
    notes: str
    apkUrl: str | None
    apkSha256: str | None
    signingCertSha256: str | None


@dataclass(frozen=True)
class Published:
    version_code: int
    version_name: str
    sha256: str
    cert_sha256: str
    path: Path


def load_published(release_dir: str) -> Published | None:
    """Reads ``latest.json`` from the release dir; anything malformed means no release."""
    if not release_dir:
        return None
    root = Path(release_dir)
    try:
        raw = json.loads((root / "latest.json").read_text(encoding="utf-8"))
    except FileNotFoundError:
        return None
    except (OSError, ValueError):
        log.error("latest.json in the release dir is unreadable; serving no published release")
        return None
    if not isinstance(raw, dict):
        log.error("latest.json is not an object; serving no published release")
        return None
    code = raw.get("version_code")
    name = raw.get("version_name")
    sha = raw.get("sha256")
    cert = raw.get("cert_sha256")
    file = raw.get("file")
    valid = (
        isinstance(code, int)
        and not isinstance(code, bool)
        and code > 0
        and isinstance(name, str)
        and _VERSION_NAME.match(name) is not None
        and isinstance(sha, str)
        and _HEX64.match(sha) is not None
        and isinstance(cert, str)
        and _HEX64.match(cert) is not None
        and isinstance(file, str)
        and _APK_FILE.match(file) is not None
    )
    if not valid:
        log.error("latest.json has invalid fields; serving no published release")
        return None
    assert isinstance(code, int) and isinstance(name, str)
    assert isinstance(sha, str) and isinstance(cert, str) and isinstance(file, str)
    path = root / file
    if not path.is_file():
        log.error("the APK named in latest.json is missing; serving no published release")
        return None
    return Published(code, name, sha, cert, path)


def apk_url_allowed(url: str, settings: Settings) -> bool:
    try:
        parsed = urlparse(url)
        port = parsed.port
    except ValueError:
        return False
    if parsed.scheme != "https":
        return False
    if parsed.username is not None or parsed.password is not None:
        return False
    if port not in (None, 443):
        return False
    host = (parsed.hostname or "").lower()
    if host not in settings.app_apk_allowed_hosts:
        return False
    path = parsed.path or ""
    if ".." in path or "%2e" in path.lower():
        return False
    return not (host == "github.com" and not path.startswith(RELEASES_PATH))


def _own_apk_url(settings: Settings) -> str | None:
    base = settings.public_base_url
    if not base:
        return None
    if urlparse(base).scheme != "https":
        log.error("public base url is not https; not serving the published release")
        return None
    return (base if base.endswith("/") else base + "/") + APK_PATH


@router.get("/version", response_model=VersionInfo)
async def version(container: ContainerDep) -> VersionInfo:
    s = container.settings
    published = load_published(s.app_release_dir)
    own_url = _own_apk_url(s)
    if published is not None and own_url is not None:
        return VersionInfo(
            latestVersionCode=published.version_code,
            latestVersionName=published.version_name,
            minSupportedVersionCode=published.version_code,
            mandatory=True,
            notes=s.app_update_notes,
            apkUrl=own_url,
            apkSha256=published.sha256,
            signingCertSha256=published.cert_sha256,
        )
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
        apkSha256=(s.app_apk_sha256 or None) if apk_url else None,
        signingCertSha256=s.app_signing_cert_sha256 or None,
    )


@router.get("/apk", response_class=FileResponse, responses={404: {"description": "No published release"}})
async def apk(container: ContainerDep) -> FileResponse:
    published = load_published(container.settings.app_release_dir)
    if published is None:
        raise HTTPException(status_code=status.HTTP_404_NOT_FOUND, detail="no published release")
    return FileResponse(
        published.path,
        media_type=APK_MIME,
        filename=published.path.name,
        headers={"X-Content-SHA256": published.sha256, "Cache-Control": "no-store"},
    )
