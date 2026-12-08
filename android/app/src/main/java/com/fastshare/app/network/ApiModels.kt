package com.fastshare.app.network

import com.squareup.moshi.Json

// Models for the backend /api/v1 schemas. Field names follow shared/contract/*.json,
// which the contract tests parse, so a backend change that breaks the app fails a test.

data class RegisterRequest(val name: String, val platform: String = "android", @Json(name = "app_version") val appVersion: String)

data class TokenResponse(
    @Json(name = "device_id") val deviceId: String,
    val token: String,
    @Json(name = "expires_at") val expiresAt: String
)

data class HeartbeatResponse(val online: Boolean)

data class PairingCodeResponse(val code: String, @Json(name = "expires_at") val expiresAt: String)

data class PairingClaimRequest(val code: String)

data class PairingClaimResponse(@Json(name = "peer_device_id") val peerDeviceId: String)

data class PeerDevice(
    @Json(name = "device_id") val deviceId: String,
    val name: String,
    val platform: String,
    val online: Boolean,
    // Tink HPKE public keyset (base64url) the peer published; null until it has one.
    @Json(name = "public_key") val publicKey: String? = null,
    // SHA-256 (hex) of the peer LAN TLS certificate; null until published.
    @Json(name = "tls_pin") val tlsPin: String? = null
)

data class CreateTransferRequest(
    @Json(name = "target_device_id") val targetDeviceId: String,
    val filename: String,
    @Json(name = "mime_type") val mimeType: String,
    @Json(name = "size_bytes") val sizeBytes: Long,
    val sha256: String,
    // Held transfers wait at READY until the receiver's release gesture claims them.
    val held: Boolean = false
)

data class TransferView(
    @Json(name = "transfer_id") val transferId: String,
    @Json(name = "source_device_id") val sourceDeviceId: String,
    @Json(name = "target_device_id") val targetDeviceId: String,
    @Json(name = "display_name") val displayName: String,
    @Json(name = "mime_type") val mimeType: String,
    @Json(name = "size_bytes") val sizeBytes: Long,
    val sha256: String,
    val state: String,
    @Json(name = "created_at") val createdAt: String,
    @Json(name = "expires_at") val expiresAt: String
)

data class GrantResponse(
    @Json(name = "transfer_id") val transferId: String,
    val grant: String,
    @Json(name = "expires_at") val expiresAt: String
)

/** Response of POST /api/v1/transfers/release: the claimed transfer and its single-use grant. */
data class ReleaseResponse(val transfer: TransferView, val grant: String, @Json(name = "expires_at") val expiresAt: String)

data class CompleteRequest(val sha256: String)

data class ErrorResponse(val detail: String)

data class AppVersionInfo(
    val latestVersionCode: Int,
    val latestVersionName: String,
    val minSupportedVersionCode: Int,
    val mandatory: Boolean,
    val notes: String,
    val apkUrl: String?,
    val apkSha256: String?,
    val signingCertSha256: String?
)

/** Response of GET /api/v1/transfers/incoming: offers waiting for this receiver. */
data class IncomingList(val items: List<TransferView>)

/** Server-to-client WebSocket frames (see shared/contract/ws_*.json). */
data class WsServerFrame(
    val type: String,
    @Json(name = "device_id") val deviceId: String? = null,
    @Json(name = "transfer_id") val transferId: String? = null,
    @Json(name = "source_device_id") val sourceDeviceId: String? = null,
    @Json(name = "display_name") val displayName: String? = null,
    @Json(name = "mime_type") val mimeType: String? = null,
    @Json(name = "size_bytes") val sizeBytes: Long? = null,
    val delivered: Boolean? = null,
    val code: String? = null,
    @Json(name = "window_seconds") val windowSeconds: Double? = null,
    // Hand Mode preload frames: preload_offer, preload_discard, preload_claimed, preload_saved, preload_failed.
    @Json(name = "preload_id") val preloadId: String? = null,
    @Json(name = "preview_size") val previewSize: Long? = null,
    @Json(name = "full_size") val fullSize: Long? = null,
    val reason: String? = null,
    @Json(name = "expires_at") val expiresAt: String? = null
)

/** Body of PUT /api/v1/devices/me/public-key. Base64url WITHOUT padding: the server rejects '='. */
data class PublicKeyRequest(@Json(name = "public_key") val publicKey: String)

/** Body of PUT /api/v1/devices/me/tls-pin: SHA-256 (lowercase hex) of this device LAN certificate. */
data class TlsPinRequest(@Json(name = "tls_pin") val tlsPin: String)

/** Body of POST /api/v1/preloads: one HPKE-sealed key bundle per recipient device id. */
data class PreloadCreateRequest(
    // 32 lowercase hex chosen by the source: the key wrap context binds it before the server sees it.
    @Json(name = "preload_id") val preloadId: String,
    @Json(name = "mime_type") val mimeType: String,
    @Json(name = "preview_size") val previewSize: Long,
    @Json(name = "full_size") val fullSize: Long,
    @Json(name = "wrapped_keys") val wrappedKeys: Map<String, String>
)

data class PreloadCreated(
    @Json(name = "preload_id") val preloadId: String,
    val recipients: List<String>,
    @Json(name = "expires_at") val expiresAt: String
)

data class PreloadClaimed(
    @Json(name = "preload_id") val preloadId: String,
    @Json(name = "source_device_id") val sourceDeviceId: String,
    @Json(name = "wrapped_key") val wrappedKey: String
)

data class PreloadResultRequest(val saved: Boolean)
