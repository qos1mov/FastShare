"""Production profile refuses insecure settings; local blobs need an explicit opt-in."""

from __future__ import annotations

from typing import Any

import pytest
from pydantic import ValidationError

from app.config import BlobBackend, Profile, Settings

BASE: dict[str, Any] = {
    "profile": Profile.PROD,
    "database_url": "postgresql+asyncpg://fastshare@127.0.0.1:1/fastshare",
    "redis_url": "redis://127.0.0.1:1/0",
}


def _settings(**kw: Any) -> Settings:
    return Settings(_env_file=None, **{**BASE, **kw})  # type: ignore[call-arg]


def test_local_blobs_without_opt_in_are_refused() -> None:
    with pytest.raises(ValidationError, match="FASTSHARE_ALLOW_LOCAL_BLOBS_IN_PROD"):
        _settings(blob_backend=BlobBackend.LOCAL, blob_local_dir="/srv/fastshare/blobs")


def test_local_blobs_with_opt_in_and_absolute_dir_are_accepted() -> None:
    s = _settings(blob_backend=BlobBackend.LOCAL, allow_local_blobs_in_prod=True, blob_local_dir="/srv/fastshare/blobs")
    assert s.blob_local_dir == "/srv/fastshare/blobs"
    assert s.allow_local_blobs_in_prod is True


def test_local_blobs_with_opt_in_and_relative_dir_are_refused() -> None:
    with pytest.raises(ValidationError, match="absolute path"):
        _settings(blob_backend=BlobBackend.LOCAL, allow_local_blobs_in_prod=True, blob_local_dir="var/blobs")


def test_s3_without_bucket_is_refused() -> None:
    with pytest.raises(ValidationError, match="FASTSHARE_S3_BUCKET"):
        _settings(blob_backend=BlobBackend.S3)


def test_s3_with_bucket_is_accepted() -> None:
    assert _settings(blob_backend=BlobBackend.S3, s3_bucket="fastshare").s3_bucket == "fastshare"


@pytest.mark.parametrize(
    ("override", "message"),
    [
        ({"debug": True}, "debug must be false"),
        ({"database_url": ""}, "FASTSHARE_DATABASE_URL is required"),
        ({"redis_url": ""}, "FASTSHARE_REDIS_URL is required"),
        ({"cors_origins": ["*"]}, "must not contain"),
        ({"cors_origins": ["http://example.org"]}, "must be https"),
    ],
)
def test_opt_in_does_not_relax_other_checks(override: dict[str, Any], message: str) -> None:
    with pytest.raises(ValidationError, match=message):
        _settings(
            blob_backend=BlobBackend.LOCAL,
            allow_local_blobs_in_prod=True,
            blob_local_dir="/srv/fastshare/blobs",
            **override,
        )


def test_opt_in_is_ignored_outside_prod() -> None:
    s = Settings(_env_file=None, profile=Profile.DEV, blob_local_dir="var/blobs")  # type: ignore[call-arg]
    assert s.allow_local_blobs_in_prod is False
