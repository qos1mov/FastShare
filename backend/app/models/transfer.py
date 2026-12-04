from pydantic import BaseModel, Field
from typing import Optional
from datetime import datetime
from enum import Enum

class TransferState(str, Enum):
    CREATED = "created"
    UPLOADING = "uploading"
    READY = "ready"
    OFFERED = "offered"
    ACCEPTED = "accepted"
    DOWNLOADING = "downloading"
    COMPLETED = "completed"
    REJECTED = "rejected"
    EXPIRED = "expired"
    CANCELLED = "cancelled"
    FAILED = "failed"

class TransferCreateRequest(BaseModel):
    source_device_id: str
    target_device_id: Optional[str] = None
    filename: str
    mime_type: str = "image/jpeg"
    size_bytes: int = Field(..., gt=0, le=50_000_000)  # 50MB max
    checksum_sha256: str

class TransferInfo(BaseModel):
    transfer_id: str
    source_device_id: str
    target_device_id: Optional[str]
    filename: str
    mime_type: str
    size_bytes: int
    checksum_sha256: str
    state: TransferState
    created_at: datetime
    expires_at: datetime
