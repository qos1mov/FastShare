# FastShare Security & Privacy

## Principles

1. Every photo is private user data.
2. Camera frames never leave the device.
3. Transfers require explicit authorization.
4. No permanent server-side photo retention by default.

## Threat Model (Summary)

| Threat | Mitigation |
|--------|------------|
| Unauthorized download | Short-lived auth token + receiver accept |
| IDOR on transfer | UUID keys + ownership checks |
| Checksum mismatch | SHA-256 verified on upload |
| Oversized upload | 50 MB hard limit |
| Token replay | Token bound to device; short session |
| Path traversal | UUID-only object names |
| Camera privacy | On-device only; user-controlled mode |
| MITM | HTTPS only in production |

## Device Identity

- Random UUID `device_id` issued at registration.
- Opaque bearer token (not the device_id).
- Heartbeat required to stay "online".
- IP address is never used as identity.

## Transfer Authorization

1. Source creates transfer + uploads with checksum.
2. Source signals offer via WebSocket.
3. Receiver must call `/accept` (or pre-authorize).
4. Only then may receiver download.

## Camera

- Activated only in Hand Transfer Mode.
- Processed entirely on-device (MediaPipe).
- Clear UI indicator when camera is active.
- User can disable at any time.

## Data Retention

- Uploaded objects stored under `/tmp/fastshare_uploads` (dev) with TTL.
- Production: object storage with automatic expiration (15–30 min).
- No analytics of photo content.

## Recommendations for Production

- Replace in-memory store with PostgreSQL + Redis.
- Add rate limiting (per device / IP).
- Certificate pinning on Android client.
- Signed short-lived download URLs.
- Audit logging of transfer events (metadata only).
