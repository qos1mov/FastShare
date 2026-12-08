"""Application settings.

Three profiles:
- dev: zero infrastructure (in-memory stores, local blob directory).
- test: like dev, deterministic, used by pytest.
- prod: requires PostgreSQL, Redis and S3-compatible storage, and refuses to
  start when an insecure default is still in place.
"""

from __future__ import annotations

import os
from enum import StrEnum
from functools import lru_cache

from pydantic import Field, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict


class Profile(StrEnum):
    DEV = "dev"
    TEST = "test"
    PROD = "prod"


class BlobBackend(StrEnum):
    LOCAL = "local"
    S3 = "s3"


class Settings(BaseSettings):
    model_config = SettingsConfigDict(env_prefix="FASTSHARE_", env_file=".env", extra="ignore")

    profile: Profile = Profile.DEV
    debug: bool = False

    # Infrastructure. Empty means in-memory (dev and test only).
    database_url: str = ""
    redis_url: str = ""

    blob_backend: BlobBackend = BlobBackend.LOCAL
    # Dev default: relative to the backend folder and git-ignored. Prod requires S3 unless
    # allow_local_blobs_in_prod is set, and then this must be an absolute path (single-host deploy).
    blob_local_dir: str = "var/blobs"
    allow_local_blobs_in_prod: bool = False
    s3_bucket: str = ""
    s3_endpoint_url: str = ""
    s3_region: str = "us-east-1"

    # CORS: explicit origins only; never a wildcard together with credentials.
    cors_origins: list[str] = Field(default_factory=list)

    # Tokens and pairing.
    token_ttl_seconds: int = Field(default=30 * 24 * 3600, gt=0)
    pairing_code_ttl_seconds: int = Field(default=300, gt=0)
    pairing_code_length: int = Field(default=8, ge=6, le=8)

    # Rate limits on registration (token bucket).
    register_rate_per_ip_per_minute: int = Field(default=10, gt=0)
    register_rate_global_per_minute: int = Field(default=600, gt=0)
    # Per-device limit on every /api/v1/transfers route (token bucket).
    transfer_rate_per_device_per_minute: int = Field(default=120, gt=0)
    # Per-device limit on POST /devices/pairing/claim, so pairing codes cannot be brute-forced.
    pairing_claim_rate_per_device_per_minute: int = Field(default=10, gt=0)

    # Transfers.
    max_upload_bytes: int = Field(default=50 * 1024 * 1024, gt=0)
    upload_chunk_bytes: int = Field(default=64 * 1024, gt=0)
    transfer_ttl_seconds: int = Field(default=15 * 60, gt=0)
    download_grant_ttl_seconds: int = Field(default=120, gt=0)
    cleanup_interval_seconds: int = Field(default=60, gt=0)
    allowed_mime_types: list[str] = Field(
        default_factory=lambda: ["image/jpeg", "image/png", "image/webp", "image/heic", "image/heif"]
    )

    # Presence and WebSocket.
    presence_ttl_seconds: int = Field(default=60, gt=0)
    ws_auth_timeout_seconds: float = Field(default=5.0, gt=0)
    ws_max_message_bytes: int = Field(default=16 * 1024, gt=0)
    ws_ping_interval_seconds: float = Field(default=20.0, gt=0)
    ws_ping_timeout_seconds: float = Field(default=20.0, gt=0)
    gesture_correlation_window_seconds: float = Field(default=8.0, gt=0)

    # Hand Mode speculative preloads: ciphertext lives only in process memory for this long.
    preload_ttl_seconds: int = Field(default=60, gt=0)
    preload_max_recipients: int = Field(default=8, gt=0)
    # Sum of ciphertext bytes held by the relay across all live preloads.
    preload_relay_max_bytes: int = Field(default=256 * 1024 * 1024, gt=0)
    # A reader waiting for the next chunk gives up after this long without progress.
    preload_read_idle_seconds: float = Field(default=15.0, gt=0)

    # Update metadata served by /api/v1/app/version.
    app_latest_version_code: int = 1
    app_latest_version_name: str = "0.1.0"
    app_min_supported_version_code: int = 1
    app_update_mandatory: bool = False
    app_update_notes: str = ""
    app_apk_url: str = ""
    app_apk_sha256: str = ""
    app_signing_cert_sha256: str = ""
    # Directory the release timer fills (latest.json plus the APK); empty disables it.
    app_release_dir: str = ""
    # Public https base URL of this backend, used to build the APK download URL.
    public_base_url: str = ""
    app_apk_allowed_hosts: list[str] = Field(default_factory=lambda: ["github.com", "objects.githubusercontent.com"])

    @model_validator(mode="after")
    def _refuse_insecure_prod(self) -> Settings:
        if self.profile is not Profile.PROD:
            return self
        problems: list[str] = []
        if self.debug:
            problems.append("debug must be false")
        if not self.database_url:
            problems.append("FASTSHARE_DATABASE_URL is required")
        if not self.redis_url:
            problems.append("FASTSHARE_REDIS_URL is required")
        if self.blob_backend is BlobBackend.S3:
            if not self.s3_bucket:
                problems.append("blob_backend must be s3 with FASTSHARE_S3_BUCKET set")
        elif not self.allow_local_blobs_in_prod:
            problems.append(
                "blob_backend must be s3 with FASTSHARE_S3_BUCKET set, or set FASTSHARE_ALLOW_LOCAL_BLOBS_IN_PROD=true"
            )
        elif not os.path.isabs(self.blob_local_dir):
            problems.append("FASTSHARE_BLOB_LOCAL_DIR must be an absolute path when local blobs are allowed in prod")
        if any(o.strip() == "*" for o in self.cors_origins):
            problems.append("cors_origins must not contain '*'")
        if any(o.startswith("http://") for o in self.cors_origins):
            problems.append("cors_origins must be https")
        if problems:
            raise ValueError("Insecure production configuration: " + "; ".join(problems))
        return self

    @property
    def uses_memory_stores(self) -> bool:
        return not self.database_url


@lru_cache
def get_settings() -> Settings:
    return Settings()
