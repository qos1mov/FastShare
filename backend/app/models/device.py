from pydantic import BaseModel, Field
from typing import Optional
from datetime import datetime
import uuid

class DeviceRegisterRequest(BaseModel):
    name: str = Field(..., min_length=1, max_length=64)
    platform: str = "android"
    app_version: str = "0.1.0"

class DeviceInfo(BaseModel):
    device_id: str
    name: str
    platform: str
    app_version: str
    last_seen: datetime
    online: bool = True

class DeviceRegisterResponse(BaseModel):
    device_id: str
    token: str
    expires_in: int = 86400
