"""
FastShare Backend
Device registration, presence, transfer sessions, WebSocket signaling.
"""
from fastapi import FastAPI
from fastapi.middleware.cors import CORSMiddleware

app = FastAPI(
    title="FastShare API",
    version="0.1.0",
    description="Backend for FastShare cross-device photo transfer",
)

app.add_middleware(
    CORSMiddleware,
    allow_origins=["*"],  # tighten in production
    allow_credentials=True,
    allow_methods=["*"],
    allow_headers=["*"],
)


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
