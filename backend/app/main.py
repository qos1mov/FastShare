"""
FastShare Backend
Device registration, presence, transfer sessions, signaling.
"""
from fastapi import FastAPI, WebSocket, WebSocketDisconnect
from fastapi.middleware.cors import CORSMiddleware
from app.api import devices, transfers
from app.services.store import store
import json

app = FastAPI(
    title="FastShare API",
    version="0.1.0",
    description="Backend for FastShare cross-device photo transfer",
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)

app.include_router(devices.router)
app.include_router(transfers.router)

# Simple in-memory WS connections: device_id -> WebSocket
ws_clients: dict[str, WebSocket] = {}


@app.get("/health")
async def health():
    return {"status": "ok", "service": "fastshare-backend", "version": "0.1.0"}


@app.get("/v1/version")
async def version():
    return {
        "api_version": "v1",
        "min_android_version_code": 1,
        "latest_android_version_code": 1,
        "latest_android_version_name": "0.1.0",
        "mandatory_update": False,
    }


@app.websocket("/v1/ws")
async def websocket_endpoint(websocket: WebSocket):
    await websocket.accept()
    device_id: str | None = None
    try:
        # First message must be auth: {"type":"auth","token":"..."}
        raw = await websocket.receive_text()
        msg = json.loads(raw)
        if msg.get("type") != "auth" or not msg.get("token"):
            await websocket.close(code=4001)
            return
        device_id = store.get_device_id_by_token(msg["token"])
        if not device_id:
            await websocket.close(code=4001)
            return
        ws_clients[device_id] = websocket
        store.heartbeat(device_id)
        await websocket.send_json({"type": "auth_ok", "device_id": device_id})

        while True:
            data = await websocket.receive_text()
            payload = json.loads(data)
            msg_type = payload.get("type")

            if msg_type == "heartbeat":
                store.heartbeat(device_id)
                await websocket.send_json({"type": "heartbeat_ack"})

            elif msg_type == "drag_state":
                # Broadcast drag state to target or all online peers
                target = payload.get("target_device_id")
                event = {
                    "type": "drag_state",
                    "source_device_id": device_id,
                    "state": payload.get("state"),
                    "photo_id": payload.get("photo_id"),
                }
                if target and target in ws_clients:
                    await ws_clients[target].send_json(event)
                else:
                    for did, ws in list(ws_clients.items()):
                        if did != device_id:
                            try:
                                await ws.send_json(event)
                            except Exception:
                                pass

            elif msg_type == "transfer_offer":
                target = payload.get("target_device_id")
                if target and target in ws_clients:
                    await ws_clients[target].send_json({
                        "type": "transfer_offer",
                        "transfer_id": payload.get("transfer_id"),
                        "source_device_id": device_id,
                        "filename": payload.get("filename"),
                    })

    except WebSocketDisconnect:
        pass
    except Exception:
        pass
    finally:
        if device_id and ws_clients.get(device_id) is websocket:
            del ws_clients[device_id]
