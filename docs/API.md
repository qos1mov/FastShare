# FastShare API (v1)

This file lists every route exposed by `backend/app`. It was checked against the live `/openapi.json` (30 operations) on 2026-12-08. The WebSocket route is not part of OpenAPI and is documented from `backend/app/api/v1/ws.py`.

Base URL: `https://<host>/` (release builds take it from `FASTSHARE_PROD_URL`; debug builds use `fastshareLocalUrl`, default `http://127.0.0.1:8000/`, reached from an emulator or USB phone with `adb reverse tcp:8000 tcp:8000`).

## Auth

Every route marked **auth** needs the opaque bearer token returned by `POST /api/v1/devices/register`:

```
Authorization: Bearer <token>
```

The server stores only the SHA-256 of the token. Validation errors return `422` with `HTTPValidationError`.

## Health

| Method | Path | Auth | Response |
|--------|------|------|----------|
| GET | `/healthz` | no | `{"status": "ok"}` |
| GET | `/readyz` | no | `{"status", "checks": {"database", "presence", "blob_store"}}` |

## App version

| Method | Path | Auth | Response |
|--------|------|------|----------|
| GET | `/api/v1/app/version` | no | `VersionInfo`: `latestVersionCode`, `latestVersionName`, `minSupportedVersionCode`, `mandatory`, `notes`, `apkUrl`, `apkSha256`, `signingCertSha256` |
| GET | `/api/v1/app/apk` | no | the published release APK (`application/vnd.android.package-archive`, header `X-Content-SHA256`); 404 when none is published |

`apkUrl` is served only for hosts in the allowlist (`app_apk_allowed_hosts`); otherwise it is `null`.

With `FASTSHARE_APP_RELEASE_DIR` and an https `FASTSHARE_PUBLIC_BASE_URL` set, the release that the server timer published in `latest.json` wins: it is served as mandatory, with `minSupportedVersionCode` equal to it, and `apkUrl` points at `GET /api/v1/app/apk` on this backend. An older app cannot be used until it installs that release.

## Devices

| Method | Path | Auth | Request | Response |
|--------|------|------|---------|----------|
| POST | `/api/v1/devices/register` | no | `RegisterRequest`: `name`, `platform`, `app_version` | 201 `TokenResponse`: `device_id`, `token`, `expires_at` |
| POST | `/api/v1/devices/me/heartbeat` | auth | none | `HeartbeatResponse`: `online` |
| POST | `/api/v1/devices/me/rotate` | auth | none | `TokenResponse` (the old token stops working) |
| POST | `/api/v1/devices/me/revoke` | auth | none | 204 |
| PUT | `/api/v1/devices/me/public-key` | auth | `PublicKeyRequest`: `public_key` (Tink HPKE public keyset, base64url, 16-1024 chars) | 204; 409 when a different key is already published (the first key wins) |
| PUT | `/api/v1/devices/me/tls-pin` | auth | `TlsPinRequest`: `tls_pin` (SHA-256 of the DER certificate this device serves on the LAN, 64 lowercase hex, `^[0-9a-f]{64}$`) | 204; the same pin again 204; 409 when a different pin is already set (the first pin wins) |
| POST | `/api/v1/devices/pairing/code` | auth | none | 201 `PairingCodeResponse`: `code`, `expires_at` |
| POST | `/api/v1/devices/pairing/claim` | auth | `PairingClaimRequest`: `code` | `PairingClaimResponse`: `peer_device_id` |
| GET | `/api/v1/devices` | auth | query `limit` (1-200, default 100), `after` (last `device_id` of the previous page); ordered by `device_id` | list of `PeerDevice`: `device_id`, `name`, `platform`, `online`, `public_key`, `tls_pin` (each null until published; paired devices only) |

## Transfers

| Method | Path | Auth | Request | Response |
|--------|------|------|---------|----------|
| POST | `/api/v1/transfers` | auth | `CreateTransferRequest`: `target_device_id`, `filename`, `mime_type`, `size_bytes`, `sha256`, `held`; optional header `Idempotency-Key` | 201 `TransferView`; the same key with the same body returns the stored transfer, with a different body 409 |
| GET | `/api/v1/transfers/incoming` | auth | none (receiver) | `IncomingList`: `items` (offered, unexpired `TransferView`s for this receiver, oldest first) |
| GET | `/api/v1/transfers/{transfer_id}` | auth | none | `TransferView` |
| PUT | `/api/v1/transfers/{transfer_id}/content` | auth | raw body (source only) | `TransferView` |
| POST | `/api/v1/transfers/{transfer_id}/accept` | auth | none (receiver) | `GrantResponse`: `transfer_id`, `grant`, `expires_at` |
| GET | `/api/v1/transfers/{transfer_id}/content` | auth | header `X-Download-Grant` | file body; response headers `X-Content-SHA256`, `X-Content-Type-Options: nosniff` |
| POST | `/api/v1/transfers/{transfer_id}/complete` | auth | `CompleteRequest`: `sha256` | `TransferView` |
| POST | `/api/v1/transfers/{transfer_id}/reject` | auth | none (receiver) | `TransferView` |
| POST | `/api/v1/transfers/{transfer_id}/cancel` | auth | none (source) | `TransferView` |
| POST | `/api/v1/transfers/{transfer_id}/hand-left` | auth | none (source, held transfers only) | `TransferView` |
| POST | `/api/v1/transfers/release` | auth | none (receiver) | `ReleaseResponse`: `transfer`, `grant`, `expires_at` |

`TransferView` fields: `transfer_id`, `source_device_id`, `target_device_id`, `display_name`, `mime_type`, `size_bytes`, `sha256`, `state`, `created_at`, `expires_at`.

Non-participants get `404` for every transfer route, so a guessed ID looks the same as a missing one. A download grant is single use, short lived and bound to one transfer.

### Paired drop (gesture correlation)

1. The source creates the transfer with `held: true` and uploads the content; it waits in the ready state.
2. When the hand leaves the source screen, the source calls `hand-left`.
3. The receiver calls `release` inside the correlation window (`gesture_correlation_window_seconds`, default 8 s). The newest matching `hand-left` wins, the transfer is accepted and a grant is returned. Replays and concurrent releases get no second grant.

## Rate limits

Token buckets, refilled continuously over one minute. A limited call gets `429` with a `Retry-After` header (whole seconds until the next token) and a JSON `detail`.

| Scope | Routes | Setting (env) | Default |
|-------|--------|---------------|---------|
| per device | every `/api/v1/transfers` route | `FASTSHARE_TRANSFER_RATE_PER_DEVICE_PER_MINUTE` | 120 |
| per client IP | `POST /api/v1/devices/register` | `FASTSHARE_REGISTER_RATE_PER_IP_PER_MINUTE` | 10 |
| global | `POST /api/v1/devices/register` | `FASTSHARE_REGISTER_RATE_GLOBAL_PER_MINUTE` | 600 |

Authentication runs first, so a call without a valid token gets `401` and is not charged. The buckets are in-process: with more than one worker each worker counts on its own. The Android client retries `429` after `Retry-After` (capped at 8 s) and `5xx` with backoff, for transfer creation (same `Idempotency-Key`) and downloads only.

## WebSocket

`WS /api/v1/ws`

- Auth with the `Authorization` header, or with a first frame carrying the token within `ws_auth_timeout_seconds` (default 5 s). A bad, revoked or late token closes with code 4401.
- Frames larger than `ws_max_message_bytes` (default 16 KiB) close with 1009.
- A newer session for the same device closes the older one with 4409.
- Transfer offers take the source from the authenticated session; forged offers and offers from the receiver are refused.
- When an upload finishes and the transfer becomes `offered`, the server pushes a `transfer_offer` frame to the connected receiver. A receiver that was offline gets the same offers from `GET /api/v1/transfers/incoming` after it reconnects.
- When the source reports `hand-left` for a held transfer, the server pushes `transfer_incoming` (`transfer_id`, `source_device_id`, `window_seconds`) to the connected receiver, which then acts as the receiving side until the window ends.

## Preloads (Hand Mode)

Speculative encrypted preloads. The source pushes one AES-256-GCM ciphertext to every online paired device while the hand is still closing; each recipient key in `wrapped_keys` is sealed (HPKE) to that recipient's published public key, so the server never holds a usable key. Preloads live in process memory only for `preload_ttl_seconds` (60 s); parts are streamed through an in-memory relay so a receiver reads while the source still uploads. Non-participants get `404`.

| Method | Path | Auth | Request | Response |
|--------|------|------|---------|----------|
| POST | `/api/v1/preloads` | auth | `PreloadCreate`: `mime_type`, `preview_size`, `full_size`, `wrapped_keys` (paired recipients with a public key, at most `preload_max_recipients`) | `201` `PreloadCreated`: `preload_id`, `recipients`, `expires_at`; sends `preload_offer` to each recipient |
| PUT | `/api/v1/preloads/{preload_id}/parts/{part}` | auth (source) | ciphertext stream, `part` is `preview` or `full`, exact declared size | `204`; `409` closed or already uploaded, `422` size mismatch, `503` relay full |
| GET | `/api/v1/preloads/{preload_id}/parts/{part}` | auth (recipient) | none | ciphertext stream, already-written chunks first; `410` when discarded or completed |
| POST | `/api/v1/preloads/{preload_id}/claim` | auth (recipient) | none | `PreloadClaimed`: `preload_id`, `source_device_id`, `wrapped_key`; first claim wins, others get `409` and a `preload_discard` frame |
| POST | `/api/v1/preloads/{preload_id}/discard` | auth (source) | none | `204`; relay copy dropped, recipients get `preload_discard` |
| POST | `/api/v1/preloads/{preload_id}/result` | auth (winner) | `PreloadResult`: `saved` | `204`; source gets `preload_saved` or `preload_failed` (boomerang) |

WebSocket frames sent by these routes: `preload_offer`, `preload_discard` (`reason`: `claimed` or `released`), `preload_claimed`, `preload_saved`, `preload_failed`.
