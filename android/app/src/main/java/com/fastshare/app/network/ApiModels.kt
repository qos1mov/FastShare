package com.fastshare.app.network

import com.squareup.moshi.Json

data class DeviceRegisterRequest(
    val name: String,
    val platform: String = "android",
    @Json(name = "app_version") val appVersion: String = "0.1.0"
)

data class DeviceRegisterResponse(
    @Json(name = "device_id") val deviceId: String,
    val token: String,
    @Json(name = "expires_in") val expiresIn: Int
)

data class DeviceInfo(
    @Json(name = "device_id") val deviceId: String,
    val name: String,
    val platform: String,
    @Json(name = "app_version") val appVersion: String,
    @Json(name = "last_seen") val lastSeen: String,
    val online: Boolean
)

data class TransferCreateRequest(
    @Json(name = "source_device_id") val sourceDeviceId: String,
    @Json(name = "target_device_id") val targetDeviceId: String? = null,
    val filename: String,
    @Json(name = "mime_type") val mimeType: String = "image/jpeg",
    @Json(name = "size_bytes") val sizeBytes: Long,
    @Json(name = "checksum_sha256") val checksumSha256: String
)

data class TransferInfo(
    @Json(name = "transfer_id") val transferId: String,
    @Json(name = "source_device_id") val sourceDeviceId: String,
    @Json(name = "target_device_id") val targetDeviceId: String?,
    val filename: String,
    @Json(name = "mime_type") val mimeType: String,
    @Json(name = "size_bytes") val sizeBytes: Long,
    @Json(name = "checksum_sha256") val checksumSha256: String,
    val state: String,
    @Json(name = "created_at") val createdAt: String,
    @Json(name = "expires_at") val expiresAt: String
)

data class VersionInfo(
    @Json(name = "api_version") val apiVersion: String,
    @Json(name = "min_android_version_code") val minAndroidVersionCode: Int,
    @Json(name = "latest_android_version_code") val latestAndroidVersionCode: Int,
    @Json(name = "latest_android_version_name") val latestAndroidVersionName: String,
    @Json(name = "mandatory_update") val mandatoryUpdate: Boolean
)
