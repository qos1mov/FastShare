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

## Photo metadata (EXIF)

FastShare sends a photo byte for byte. It does not re-encode the image and does not remove metadata. EXIF data stays in the file: the camera model, the time the photo was taken and, when the camera recorded it, the GPS location. The receiver gets this metadata with the photo.

The server keeps the file, metadata included, only until the transfer completes or expires (`transfer_ttl_seconds`, default 15 min) and cleanup runs. The server does not read or log EXIF.

To share a photo without its location, turn off location tagging in the camera app, or remove the location from the photo before sending it.

## Update check

Each time the app comes to the foreground it calls `GET /api/v1/app/version`. The request carries no token and no device ID. Every newer release is mandatory: the app is blocked until it is installed. If the first check fails because there is no network, the app still opens; a block once shown is not lifted by a later failed check. The APK is downloaded from this app's own server or from GitHub release assets and is installed only after the user confirms in the Android installer, its SHA-256 matches, and its package, version and signing certificate match the installed app.

## Permissions

The manifest no longer requests Bluetooth permissions; no code used them.
