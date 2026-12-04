# FastShare

**Physical cross-device photo sharing for Android**

Press and hold is not enough — FastShare aims for real hand tracking: grab a photo with your hand, move it through the air, and drop it on another phone.

> **Honest limitation:** True pixel-perfect screen-to-screen dragging is not possible with public Android APIs. We implement a hybrid of on-device hand tracking (MediaPipe), presence, and explicit receiver authorization, and we document every limitation.

## Repository

https://github.com/qos1mov/FastShare

## Current Status (2026-12-04)

| Area | Status |
|------|--------|
| Architecture & threat model | Done |
| Android skeleton (Compose) | Done |
| MediaStore gallery | Done |
| GestureStateMachine + unit tests | Done |
| FastAPI backend (devices, transfers, WS) | Done |
| CI workflow | Done |
| MediaPipe integration | Planned |
| Physical cross-device spatial UX | Research / partial |
| Signed release APK | Blocked (no signing key in CI yet) |
| Real device testing | Not yet (no device attached) |

## Structure

```
android/     Kotlin + Jetpack Compose app
backend/     Python FastAPI
docs/        Architecture, API, Security, Compatibility
.github/     CI
```

## Backend quick start

```bash
cd backend
python3 -m venv .venv
source .venv/bin/activate
export PYO3_USE_ABI3_FORWARD_COMPATIBILITY=1   # if Python >= 3.14
pip install -r requirements.txt
uvicorn app.main:app --reload --host 0.0.0.0 --port 8000
```

## Android

```bash
cd android
# set sdk.dir in local.properties
./gradlew assembleDebug
```

## Documentation

- [Architecture](docs/ARCHITECTURE.md)
- [API](docs/API.md)
- [Security](docs/SECURITY.md)
- [Device Compatibility](docs/DEVICE_COMPATIBILITY.md)
- [Roadmap](docs/IMPLEMENTATION_ROADMAP.md)

## License

Apache License 2.0
