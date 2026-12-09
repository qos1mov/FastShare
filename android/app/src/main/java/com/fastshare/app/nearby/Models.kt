package com.fastshare.app.nearby

/** A paired phone as the UI lists it. [online] means connected and authenticated right now. */
data class PeerDevice(val deviceId: String, val name: String, val platform: String, val online: Boolean)

/** A photo that is moving between two phones (or just arrived). */
data class TransferView(
    val transferId: String,
    val sourceDeviceId: String,
    val targetDeviceId: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val sha256: String,
    val state: String,
    val createdAt: String,
    val expiresAt: String
)

/** The photo a release gesture claimed; [grant] names it in the local claim table. */
data class ReleaseResponse(val transfer: TransferView, val grant: String, val expiresAt: String)
