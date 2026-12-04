# FastShare API (v1)

Base URL: `https://<host>`

## Auth

Most endpoints require:
```
Authorization: Bearer <token>
```
Token is returned from `POST /v1/devices/register`.

## Devices

### Register
`POST /v1/devices/register`
```json
{ "name": "Pixel 8", "platform": "android", "app_version": "0.1.0" }
```
Response: `{ "device_id", "token", "expires_in" }`

### Heartbeat
`POST /v1/devices/heartbeat`

### List online
`GET /v1/devices/online`

## Transfers

### Create
`POST /v1/transfers`
```json
{
  "source_device_id": "...",
  "target_device_id": null,
  "filename": "IMG_001.jpg",
  "mime_type": "image/jpeg",
  "size_bytes": 1234567,
  "checksum_sha256": "abc..."
}
```

### Upload
`POST /v1/transfers/{id}/upload` (multipart file)

### Accept / Reject
`POST /v1/transfers/{id}/accept`
`POST /v1/transfers/{id}/reject`

## WebSocket

`WS /v1/ws`

1. Client sends: `{ "type": "auth", "token": "..." }`
2. Server replies: `{ "type": "auth_ok", "device_id": "..." }`
3. Messages:
   - `{ "type": "heartbeat" }`
   - `{ "type": "drag_state", "state": "HOLDING", "photo_id": "...", "target_device_id": "..." }`
   - `{ "type": "transfer_offer", "transfer_id": "...", "filename": "..." }`

## Version

`GET /v1/version` — used by app update checker.
