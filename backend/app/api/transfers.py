from fastapi import APIRouter, Depends, HTTPException, UploadFile, File
from fastapi.responses import FileResponse
from app.models.transfer import TransferCreateRequest, TransferInfo, TransferState
from app.api.devices import require_device
from app.services.store import store
import hashlib
from pathlib import Path

router = APIRouter(prefix="/v1/transfers", tags=["transfers"])

UPLOAD_DIR = Path("/tmp/fastshare_uploads")
UPLOAD_DIR.mkdir(parents=True, exist_ok=True)


@router.post("", response_model=TransferInfo)
async def create_transfer(
    req: TransferCreateRequest,
    device_id: str = Depends(require_device),
):
    if req.source_device_id != device_id:
        raise HTTPException(status_code=403, detail="source_device_id must match authenticated device")
    info = store.create_transfer(
        source_device_id=req.source_device_id,
        target_device_id=req.target_device_id,
        filename=req.filename,
        mime_type=req.mime_type,
        size_bytes=req.size_bytes,
        checksum_sha256=req.checksum_sha256,
    )
    return info


@router.get("/{transfer_id}", response_model=TransferInfo)
async def get_transfer(transfer_id: str, device_id: str = Depends(require_device)):
    t = store.get_transfer(transfer_id)
    if not t:
        raise HTTPException(status_code=404, detail="Transfer not found")
    if t.target_device_id and device_id not in (t.source_device_id, t.target_device_id):
        raise HTTPException(status_code=403, detail="Not authorized for this transfer")
    if not t.target_device_id and device_id != t.source_device_id:
        # allow potential receivers to inspect READY offers in future; for now source only if unbound
        pass
    return t


@router.post("/{transfer_id}/upload")
async def upload_file(
    transfer_id: str,
    file: UploadFile = File(...),
    device_id: str = Depends(require_device),
):
    t = store.get_transfer(transfer_id)
    if not t:
        raise HTTPException(status_code=404, detail="Transfer not found")
    if t.source_device_id != device_id:
        raise HTTPException(status_code=403, detail="Only source can upload")
    if t.state not in (TransferState.CREATED, TransferState.UPLOADING):
        raise HTTPException(status_code=400, detail=f"Cannot upload in state {t.state}")

    store.update_transfer_state(transfer_id, TransferState.UPLOADING)

    dest = UPLOAD_DIR / transfer_id
    h = hashlib.sha256()
    size = 0
    with dest.open("wb") as out:
        while chunk := await file.read(1024 * 1024):
            size += len(chunk)
            if size > 50_000_000:
                dest.unlink(missing_ok=True)
                store.update_transfer_state(transfer_id, TransferState.FAILED)
                raise HTTPException(status_code=413, detail="File too large")
            h.update(chunk)
            out.write(chunk)

    digest = h.hexdigest()
    if digest != t.checksum_sha256:
        dest.unlink(missing_ok=True)
        store.update_transfer_state(transfer_id, TransferState.FAILED)
        raise HTTPException(status_code=400, detail="Checksum mismatch")

    store.update_transfer_state(transfer_id, TransferState.READY)
    return {"ok": True, "size": size, "checksum": digest}


@router.post("/{transfer_id}/accept", response_model=TransferInfo)
async def accept_transfer(transfer_id: str, device_id: str = Depends(require_device)):
    t = store.get_transfer(transfer_id)
    if not t:
        raise HTTPException(status_code=404, detail="Transfer not found")
    if t.target_device_id and t.target_device_id != device_id:
        raise HTTPException(status_code=403, detail="Not the target device")
    if t.state not in (TransferState.READY, TransferState.OFFERED):
        raise HTTPException(status_code=400, detail=f"Cannot accept in state {t.state}")
    if not t.target_device_id:
        t = t.model_copy(update={"target_device_id": device_id})
        store.transfers[transfer_id] = t
    return store.update_transfer_state(transfer_id, TransferState.ACCEPTED)


@router.post("/{transfer_id}/reject", response_model=TransferInfo)
async def reject_transfer(transfer_id: str, device_id: str = Depends(require_device)):
    t = store.get_transfer(transfer_id)
    if not t:
        raise HTTPException(status_code=404, detail="Transfer not found")
    if t.target_device_id and t.target_device_id != device_id:
        raise HTTPException(status_code=403, detail="Not the target device")
    return store.update_transfer_state(transfer_id, TransferState.REJECTED)


@router.get("/{transfer_id}/download")
async def download_file(transfer_id: str, device_id: str = Depends(require_device)):
    t = store.get_transfer(transfer_id)
    if not t:
        raise HTTPException(status_code=404, detail="Transfer not found")
    if t.target_device_id and device_id not in (t.source_device_id, t.target_device_id):
        raise HTTPException(status_code=403, detail="Not authorized for this transfer")
    if t.state not in (
        TransferState.READY,
        TransferState.OFFERED,
        TransferState.ACCEPTED,
        TransferState.DOWNLOADING,
        TransferState.COMPLETED,
    ):
        raise HTTPException(status_code=400, detail=f"Cannot download in state {t.state}")
    path = UPLOAD_DIR / transfer_id
    if not path.exists():
        raise HTTPException(status_code=404, detail="File not found on server")
    store.update_transfer_state(transfer_id, TransferState.DOWNLOADING)
    return FileResponse(path=path, media_type=t.mime_type, filename=t.filename)
