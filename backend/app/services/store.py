"""
In-memory store for development.
Replace with PostgreSQL + Redis in production.
"""
from __future__ import annotations
from datetime import datetime, timezone, timedelta
from typing import Dict, Optional, List
import secrets
import uuid
from app.models.device import DeviceInfo
from app.models.transfer import TransferInfo, TransferState

class InMemoryStore:
    def __init__(self):
        self.devices: Dict[str, DeviceInfo] = {}
        self.tokens: Dict[str, str] = {}  # token -> device_id
        self.transfers: Dict[str, TransferInfo] = {}
        self.online: Dict[str, datetime] = {}  # device_id -> last heartbeat

    def register_device(self, name: str, platform: str, app_version: str) -> tuple[str, str]:
        device_id = str(uuid.uuid4())
        token = secrets.token_urlsafe(32)
        now = datetime.now(timezone.utc)
        self.devices[device_id] = DeviceInfo(
            device_id=device_id,
            name=name,
            platform=platform,
            app_version=app_version,
            last_seen=now,
            online=True,
        )
        self.tokens[token] = device_id
        self.online[device_id] = now
        return device_id, token

    def heartbeat(self, device_id: str) -> bool:
        if device_id not in self.devices:
            return False
        now = datetime.now(timezone.utc)
        self.online[device_id] = now
        d = self.devices[device_id]
        self.devices[device_id] = d.model_copy(update={"last_seen": now, "online": True})
        return True

    def list_online_devices(self, exclude: Optional[str] = None, ttl_seconds: int = 45) -> List[DeviceInfo]:
        now = datetime.now(timezone.utc)
        result = []
        for did, last in list(self.online.items()):
            if (now - last).total_seconds() > ttl_seconds:
                if did in self.devices:
                    self.devices[did] = self.devices[did].model_copy(update={"online": False})
                continue
            if exclude and did == exclude:
                continue
            if did in self.devices:
                result.append(self.devices[did])
        return result

    def get_device_id_by_token(self, token: str) -> Optional[str]:
        return self.tokens.get(token)

    def create_transfer(
        self,
        source_device_id: str,
        target_device_id: Optional[str],
        filename: str,
        mime_type: str,
        size_bytes: int,
        checksum_sha256: str,
        ttl_minutes: int = 20,
    ) -> TransferInfo:
        transfer_id = str(uuid.uuid4())
        now = datetime.now(timezone.utc)
        info = TransferInfo(
            transfer_id=transfer_id,
            source_device_id=source_device_id,
            target_device_id=target_device_id,
            filename=filename,
            mime_type=mime_type,
            size_bytes=size_bytes,
            checksum_sha256=checksum_sha256,
            state=TransferState.CREATED,
            created_at=now,
            expires_at=now + timedelta(minutes=ttl_minutes),
        )
        self.transfers[transfer_id] = info
        return info

    def get_transfer(self, transfer_id: str) -> Optional[TransferInfo]:
        return self.transfers.get(transfer_id)

    def update_transfer_state(self, transfer_id: str, state: TransferState) -> Optional[TransferInfo]:
        t = self.transfers.get(transfer_id)
        if not t:
            return None
        updated = t.model_copy(update={"state": state})
        self.transfers[transfer_id] = updated
        return updated

store = InMemoryStore()
