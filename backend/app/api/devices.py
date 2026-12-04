from fastapi import APIRouter, Header, HTTPException, Depends
from typing import Optional, List
from app.models.device import DeviceRegisterRequest, DeviceRegisterResponse, DeviceInfo
from app.services.store import store

router = APIRouter(prefix="/v1/devices", tags=["devices"])

def require_device(authorization: Optional[str] = Header(None)) -> str:
    if not authorization or not authorization.startswith("Bearer "):
        raise HTTPException(status_code=401, detail="Missing or invalid Authorization header")
    token = authorization[7:]
    device_id = store.get_device_id_by_token(token)
    if not device_id:
        raise HTTPException(status_code=401, detail="Invalid token")
    return device_id

@router.post("/register", response_model=DeviceRegisterResponse)
async def register(req: DeviceRegisterRequest):
    device_id, token = store.register_device(req.name, req.platform, req.app_version)
    return DeviceRegisterResponse(device_id=device_id, token=token)

@router.post("/heartbeat")
async def heartbeat(device_id: str = Depends(require_device)):
    ok = store.heartbeat(device_id)
    if not ok:
        raise HTTPException(status_code=404, detail="Device not found")
    return {"ok": True}

@router.get("/online", response_model=List[DeviceInfo])
async def list_online(device_id: str = Depends(require_device)):
    return store.list_online_devices(exclude=device_id)
