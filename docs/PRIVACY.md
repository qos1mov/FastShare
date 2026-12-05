# FastShare Privacy

## Camera

The camera runs only while Hand Mode is open. Frames are processed on the phone by MediaPipe (`assets/hand_landmarker.task`, bundled in the APK) and are never uploaded, stored or sent to the server. Only gesture events derived from them (for example "hand left the screen") reach the backend, and only for a transfer the user started. Hand Mode is optional: Gallery, Devices and "Send without gesture" work without the camera.

## What the server stores

| Data | Why | How long |
|------|-----|----------|
| Device name, platform, app version, random `device_id` | registration and the paired-device list | until the device is revoked |
| SHA-256 of the bearer token (never the token itself) | authentication | token lifetime (`token_ttl_seconds`, default 30 days) |
| Pairing links between devices, short-lived pairing codes | only paired devices can see and send to each other | codes expire after `pairing_code_ttl_seconds` (default 300 s) |
| Transfer metadata (sanitized file name, MIME type, size, SHA-256, state, times) | the transfer lifecycle | until the transfer expires (`transfer_ttl_seconds`, default 15 min) and cleanup runs |
| The photo bytes | relay from sender to receiver | deleted on reject, cancel and expiry |
| Online presence | show which paired devices are online | `presence_ttl_seconds` (default 60 s) |

The server does not analyse photo content and keeps no permanent copy of photos.

## Update check

At startup the app calls `GET /api/v1/app/version`. The request carries no token and no device ID. The response tells the app whether a newer or mandatory version exists. If the network fails, the app keeps working (it fails open). An offered APK is installed only after the user confirms, its SHA-256 matches, and its signing certificate equals the installed app's.

## Permissions

The manifest no longer requests Bluetooth permissions; no code used them.
