# FastShare Architecture Document

**Version:** 0.1.0  
**Date:** 2026-12-04  
**Author:** Principal Software Architect

---

## 1. Product Vision

FastShare enables a **real cross-device photo transfer** experience where a user can press-and-hold a photo on one Android phone, physically move their hand toward a second phone, and drop the photo onto the receiving device. The interaction must feel as close as possible to dragging an object across two physical screens.

### Critical Reality Constraint
Android does **not** expose another device's touchscreen coordinates. Therefore a pure "touchscreen-to-touchscreen" drag is impossible without additional sensing. We will implement the most honest and reliable hybrid interaction possible and clearly document limitations.

---

## 2. High-Level Architecture

```
┌─────────────────────┐          ┌──────────────────────┐          ┌─────────────────────┐
│   Android Client A  │◄────────►│   FastShare Backend  │◄────────►│   Android Client B  │
│  (Source Device)    │  HTTPS   │                      │  HTTPS   │ (Receiver Device)   │
│                     │  + WS    │  - Device Registry   │  + WS    │                     │
│  - Gallery          │          │  - Presence (WS)     │          │  - Drop Target UI   │
│  - Drag Detection   │          │  - Transfer Session  │          │  - Authorization    │
│  - Upload           │          │  - Temporary Storage │          │  - Download + Save  │
│  - Optional Camera  │          │  - Auth & Pairing    │          │                     │
└─────────────────────┘          └──────────────────────┘          └─────────────────────┘
```

### Components

| Component              | Technology                          | Responsibility                                      |
|------------------------|-------------------------------------|-----------------------------------------------------|
| Android Client         | Kotlin + Jetpack Compose            | Gallery, interaction, upload/download, UI             |
| Backend API            | Python 3.14 + FastAPI               | Device registry, pairing, transfers, signaling      |
| Real-time Signaling    | WebSocket                           | Presence, drag state, transfer coordination         |
| Object Storage         | S3-compatible (MinIO / Cloudflare R2)| Temporary photo storage with TTL                    |
| Database               | PostgreSQL                          | Devices, pairings, transfer metadata                |
| Cache / Presence       | Redis (optional initially)          | Online status, short-lived session state            |

---

## 3. Cross-Device Interaction Design (Honest Approach)

### Evaluated Options

1. **Pure touchscreen drag across devices** → Impossible (no shared coordinate space).
2. **MediaPipe Hand Landmarker (camera)** → Possible but high battery/thermal cost, requires both devices to have clear view of the hand, user consent, and works poorly in low light or when phones are side-by-side facing up.
3. **BLE / Nearby Connections + edge proximity** → Good for discovery and "devices are close".
4. **QR-assisted alignment + gesture** → Reliable calibration.
5. **Hybrid (Recommended for v1)**  
   - Discover paired devices via the backend (no BLE in v1).  
   - User long-presses photo → starts upload + enters "Dragging" state.  
   - Source device shows floating drag preview.  
   - Receiver shows large animated drop target when a drag is active from a nearby/paired device.  
   - User moves hand toward the second phone and releases over the drop target (or confirms on source).  
   - Optional: Camera-based hand tracking only when both users enable "Advanced Gesture Mode".

### Gesture State Machine (Source)

```
IDLE → LONG_PRESS_DETECTED → UPLOADING → DRAGGING → RELEASED / CANCELLED
```

### Receiver State Machine

```
IDLE → NEARBY_DRAG_DETECTED → DROP_TARGET_VISIBLE → AUTHORIZE → RECEIVING → SAVED / REJECTED
```

---

## 4. Backend Design

### Core Entities

- **Device**: stable random deviceId, public name, lastHeartbeat, publicKey (optional)
- **Session / Pairing**: mutual trust between two devices
- **Transfer**: transferId, sourceDeviceId, targetDeviceId, state, checksum, size, expiresAt

### Transfer States

```
CREATED → UPLOADING → READY → OFFERED → ACCEPTED → DOWNLOADING → COMPLETED
                                          ↘ REJECTED / EXPIRED / CANCELLED / FAILED
```

### Security Principles

- Never trust IP as identity
- Short-lived signed transfer tokens
- MIME + magic-byte validation
- Checksum (SHA-256) verification
- Automatic object expiration (e.g. 15–30 min)
- Rate limiting per device
- Explicit receiver authorization for first-time or untrusted devices

---

## 5. Android Client Architecture

- **Min SDK**: 26 (Android 8.0) — balance between MediaPipe support and market coverage. Final decision after MediaPipe benchmarking.
- **UI**: Jetpack Compose, Material 3, dark/light
- **Gallery**: MediaStore + Photo Picker where appropriate
- **Networking**: OkHttp + WebSocket, WorkManager for reliable background upload/download
- **Permissions**: granular, explained in context
- **Camera**: CameraX only when Advanced Gesture Mode is enabled

---

## 6. Threat Model (Summary)

| Threat                        | Mitigation                                      |
|-------------------------------|-------------------------------------------------|
| Unauthorized download         | Signed short-lived tokens + receiver auth       |
| IDOR / path traversal         | UUID-only object keys, strict validation        |
| Replay of transfer tokens     | Nonce + short expiry + one-time use             |
| Malicious file upload         | MIME + magic bytes + size limits + virus scan later |
| Device spoofing               | Stable device identity + pairing                |
| Man-in-the-middle             | HTTPS only in release (no certificate pinning yet; see docs/SECURITY.md) |
| Battery / privacy abuse       | Camera off by default, clear consent            |

---

## 7. Deployment

- Backend: Docker + PostgreSQL + (optional) Redis + object storage
- CI/CD: `.github/workflows/ci.yml` builds and tests every push; on main the `release` job signs the APK and creates a GitHub Release (docs/RELEASE.md)
- App updates: GitHub Releases API + checksum + signature verification

---

## 8. Explicit Limitations (v1)

- True pixel-perfect screen-to-screen dragging across arbitrary phones is **not possible** with current public Android APIs.
- Camera-based hand tracking is optional, power-hungry, and not reliable in all lighting/positions.
- UWB is not assumed (limited device support).
- Physical testing will be performed on available devices; results and unsupported hardware will be documented.

---

*This document will be updated as implementation decisions are finalized.*
