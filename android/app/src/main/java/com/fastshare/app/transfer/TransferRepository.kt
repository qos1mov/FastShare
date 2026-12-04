package com.fastshare.app.transfer

import android.content.ContentResolver
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.fastshare.app.device.DeviceSession
import com.fastshare.app.network.CompleteRequest
import com.fastshare.app.network.CreateTransferRequest
import com.fastshare.app.network.FastShareApi
import com.fastshare.app.network.TransferView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink
import java.io.InputStream
import java.util.UUID

/** Opens a fresh stream over the same content each time it is called. */
fun interface StreamSource {
    fun open(): InputStream
}

/**
 * Request body that streams from [source] in 64 KB chunks. It never holds the
 * whole file in memory (audit T1). [contentLength] is known from the measuring pass.
 */
class StreamingRequestBody(
    private val source: StreamSource,
    private val mediaType: MediaType,
    private val length: Long,
    private val onProgress: (sent: Long, total: Long) -> Unit = { _, _ -> },
) : RequestBody() {
    override fun contentType(): MediaType = mediaType

    override fun contentLength(): Long = length

    override fun isOneShot(): Boolean = false

    override fun writeTo(sink: BufferedSink) {
        val buffer = ByteArray(TransferIo.BUFFER_BYTES)
        var sent = 0L
        source.open().use { input ->
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                sink.write(buffer, 0, n)
                sent += n
                onProgress(sent, length)
            }
        }
    }
}

sealed interface SendResult {
    data class Sent(val transfer: TransferView) : SendResult
    data object AlreadyInFlight : SendResult
}

/**
 * Upload and download of photos.
 * - Upload: measuring pass (size + SHA-256), create with Idempotency-Key, streamed PUT.
 * - Download: streamed into a MediaStore entry with IS_PENDING=1 through a hashing copy;
 *   published only on checksum match, deleted on mismatch, error or cancellation (T2, T3).
 * - Cancellation: Retrofit suspend calls cancel the underlying OkHttp Call (T5).
 * - A single-flight guard stops the same photo being sent twice at once (T6).
 */
class TransferRepository(
    private val api: FastShareApi,
    private val session: DeviceSession,
    private val resolver: ContentResolver,
    private val maxUploadBytes: Long = 50L * 1024 * 1024,
) {
    private val inFlightLock = Mutex()
    private val inFlight = mutableSetOf<String>()

    suspend fun send(
        imageUri: Uri,
        targetDeviceId: String,
        displayName: String,
        mimeType: String,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
    ): SendResult {
        val flightKey = "$imageUri->$targetDeviceId"
        val claimed = inFlightLock.withLock { inFlight.add(flightKey) }
        if (!claimed) return SendResult.AlreadyInFlight
        try {
            return withContext(Dispatchers.IO) {
                val source = StreamSource { resolver.openInputStream(imageUri) ?: throw java.io.FileNotFoundException(imageUri.toString()) }
                val measured = source.open().use { TransferIo.measure(it, maxUploadBytes) }
                currentCoroutineContext().ensureActive()
                val idempotencyKey = UUID.randomUUID().toString()
                val created = session.withSession {
                    api.createTransfer(
                        idempotencyKey,
                        CreateTransferRequest(
                            targetDeviceId = targetDeviceId,
                            filename = TransferIo.sanitizeDisplayName(displayName),
                            mimeType = mimeType,
                            sizeBytes = measured.sizeBytes,
                            sha256 = measured.sha256,
                        ),
                    )
                }
                val body = StreamingRequestBody(source, mimeType.toMediaType(), measured.sizeBytes, onProgress)
                val uploaded = try {
                    session.withSession { api.uploadContent(created.transferId, body) }
                } catch (e: Exception) {
                    runCatching { api.cancel(created.transferId) }
                    throw e
                }
                SendResult.Sent(uploaded)
            }
        } finally {
            inFlightLock.withLock { inFlight.remove(flightKey) }
        }
    }

    /** Accepts, downloads and saves a received photo. Returns the published MediaStore URI. */
    suspend fun receive(offer: TransferView, onProgress: (Long) -> Unit = {}): Uri = withContext(Dispatchers.IO) {
        val grant = session.withSession { api.accept(offer.transferId) }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, TransferIo.sanitizeDisplayName(offer.displayName))
            put(MediaStore.Images.Media.MIME_TYPE, offer.mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/FastShare")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val target = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("MediaStore insert failed")
        try {
            val response = api.downloadContent(offer.transferId, grant.grant)
            val measured = response.use { body ->
                val out = resolver.openOutputStream(target) ?: throw IllegalStateException("cannot open destination")
                out.use {
                    val ctx = currentCoroutineContext()
                    TransferIo.copyVerifying(
                        input = body.byteStream(),
                        output = it,
                        expectedSha256 = offer.sha256,
                        expectedSize = offer.sizeBytes,
                        isCancelled = { !ctx.isActive },
                        onProgress = onProgress,
                    )
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                resolver.update(target, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            }
            session.withSession { api.complete(offer.transferId, CompleteRequest(measured.sha256)) }
            target
        } catch (e: Throwable) {
            runCatching { resolver.delete(target, null, null) }
            throw e
        }
    }
}
