package com.fastshare.app.transfer

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.fastshare.app.device.DeviceSession
import com.fastshare.app.network.FastShareApi
import com.fastshare.app.network.TransferCreateRequest
import com.fastshare.app.network.TransferInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.MultipartBody
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.security.MessageDigest

class TransferRepository(
    private val context: Context,
    private val api: FastShareApi,
    private val session: DeviceSession
) {
    suspend fun uploadImage(
        uri: Uri,
        displayName: String,
        mimeType: String,
        targetDeviceId: String?
    ): Result<TransferInfo> = withContext(Dispatchers.IO) {
        try {
            session.ensureRegistered().getOrThrow()
            val auth = session.authHeader() ?: error("Not authenticated")
            val sourceId = session.deviceId ?: error("No device id")

            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: error("Cannot read image")
            if (bytes.size > 50_000_000) error("File too large (max 50MB)")

            val digest = MessageDigest.getInstance("SHA-256")
                .digest(bytes)
                .joinToString("") { "%02x".format(it) }

            val created = api.createTransfer(
                auth,
                TransferCreateRequest(
                    sourceDeviceId = sourceId,
                    targetDeviceId = targetDeviceId,
                    filename = displayName,
                    mimeType = mimeType,
                    sizeBytes = bytes.size.toLong(),
                    checksumSha256 = digest
                )
            )

            val body = bytes.toRequestBody(mimeType.toMediaTypeOrNull())
            val part = MultipartBody.Part.createFormData("file", displayName, body)
            api.upload(auth, created.transferId, part)

            Result.success(created)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun acceptAndSave(transferId: String, filename: String, mimeType: String): Result<Uri> =
        withContext(Dispatchers.IO) {
            try {
                session.ensureRegistered().getOrThrow()
                val auth = session.authHeader() ?: error("Not authenticated")
                api.accept(auth, transferId)

                // Download via OkHttp using same base URL
                val client = okhttp3.OkHttpClient()
                val req = okhttp3.Request.Builder()
                    .url(FastShareApi.DEFAULT_BASE_URL.trimEnd('/') + "/v1/transfers/$transferId/download")
                    .header("Authorization", auth)
                    .build()
                val resp = client.newCall(req).execute()
                if (!resp.isSuccessful) error("Download failed: ${resp.code}")
                val bytes = resp.body?.bytes() ?: error("Empty body")

                val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
                } else {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                }
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                    put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        put(MediaStore.Images.Media.IS_PENDING, 1)
                    }
                }
                val outUri = context.contentResolver.insert(collection, values)
                    ?: error("MediaStore insert failed")
                context.contentResolver.openOutputStream(outUri)?.use { it.write(bytes) }
                    ?: error("Cannot write file")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    values.clear()
                    values.put(MediaStore.Images.Media.IS_PENDING, 0)
                    context.contentResolver.update(outUri, values, null, null)
                }
                Result.success(outUri)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }
}
