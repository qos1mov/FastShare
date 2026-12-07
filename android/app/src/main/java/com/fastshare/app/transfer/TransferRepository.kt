package com.fastshare.app.transfer

import android.content.ContentResolver
import android.net.Uri
import com.fastshare.app.device.DeviceSession
import com.fastshare.app.network.CompleteRequest
import com.fastshare.app.network.CreateTransferRequest
import com.fastshare.app.network.FastShareApi
import com.fastshare.app.network.ReleaseResponse
import com.fastshare.app.network.TransferView
import java.io.InputStream
import java.util.UUID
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
    private val onProgress: (sent: Long, total: Long) -> Unit = { _, _ -> }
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
 *   Create is retried by [retry] with the same key. A failed PUT is not retried: the server marks
 *   that transfer FAILED (terminal), so it is cancelled and the caller starts a new send.
 * - Download: streamed into a MediaStore entry with IS_PENDING=1 through a hashing copy;
 *   published only on checksum match, deleted on mismatch, error or cancellation (T2, T3).
 *   A transient failure (I/O, 5xx, 429) discards the entry and downloads again from the start.
 * - Cancellation: Retrofit suspend calls cancel the underlying OkHttp Call (T5).
 * - A single-flight guard stops the same photo being sent twice at once (T6).
 */
class TransferRepository(
    private val api: FastShareApi,
    private val session: DeviceSession,
    private val resolver: ContentResolver,
    private val media: PendingMediaWriter = MediaStorePendingWriter(resolver),
    private val maxUploadBytes: Long = 50L * 1024 * 1024,
    private val retry: RetryPolicy = RetryPolicy()
) {
    private val inFlightLock = Mutex()
    private val inFlight = mutableSetOf<String>()

    suspend fun send(
        imageUri: Uri,
        targetDeviceId: String,
        displayName: String,
        mimeType: String,
        onProgress: (Long, Long) -> Unit = { _, _ -> },
        held: Boolean = false
    ): SendResult {
        val flightKey = "$imageUri->$targetDeviceId"
        val claimed = inFlightLock.withLock { inFlight.add(flightKey) }
        if (!claimed) return SendResult.AlreadyInFlight
        try {
            return withContext(Dispatchers.IO) {
                val source = StreamSource { resolver.openInputStream(imageUri) ?: throw java.io.FileNotFoundException(imageUri.toString()) }
                val measured = source.open().use { TransferIo.measure(it, maxUploadBytes) }
                // Declare what the bytes are, not what the gallery says (server sniffs and answers 415).
                val declaredMime = source.open().use { ImageMime.resolve(ImageMime.readHead(it), mimeType) }
                currentCoroutineContext().ensureActive()
                val idempotencyKey = UUID.randomUUID().toString()
                val created = retry.run {
                    session.withSession {
                        api.createTransfer(
                            idempotencyKey,
                            CreateTransferRequest(
                                targetDeviceId = targetDeviceId,
                                filename = TransferIo.sanitizeDisplayName(displayName),
                                mimeType = declaredMime,
                                sizeBytes = measured.sizeBytes,
                                sha256 = measured.sha256,
                                held = held
                            )
                        )
                    }
                }
                val body = StreamingRequestBody(source, declaredMime.toMediaType(), measured.sizeBytes, onProgress)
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

    /**
     * Accepts, downloads and saves a received photo. Returns the published content URI.
     * The entry stays pending until the SHA-256 matches; any failure or cancellation discards it.
     */
    suspend fun receive(offer: TransferView, onProgress: (Long) -> Unit = {}): String = withContext(Dispatchers.IO) {
        val grant = session.withSession { api.accept(offer.transferId) }
        downloadVerified(offer, grant.grant, onProgress)
    }

    /**
     * Receiver of a paired drop: the release call already accepted the transfer and returned the
     * grant, so this downloads and verifies it without a second accept.
     */
    suspend fun receiveReleased(release: ReleaseResponse, onProgress: (Long) -> Unit = {}): String =
        withContext(Dispatchers.IO) { downloadVerified(release.transfer, release.grant, onProgress) }

    private suspend fun downloadVerified(offer: TransferView, grant: String, onProgress: (Long) -> Unit): String {
        val (entry, measured) = retry.run { downloadOnce(offer, grant, onProgress) }
        try {
            currentCoroutineContext().ensureActive()
            val location = entry.publish()
            session.withSession { api.complete(offer.transferId, CompleteRequest(measured.sha256)) }
            return location
        } catch (e: Throwable) {
            runCatching { entry.discard() }
            currentCoroutineContext().ensureActive()
            throw e
        }
    }

    /** One download attempt into a fresh pending entry; the entry is discarded if the attempt fails. */
    private suspend fun downloadOnce(
        offer: TransferView,
        grant: String,
        onProgress: (Long) -> Unit
    ): Pair<PendingMediaEntry, TransferIo.Measured> {
        val entry = media.begin(TransferIo.sanitizeDisplayName(offer.displayName), offer.mimeType)
        try {
            val response = api.downloadContent(offer.transferId, grant)
            val measured = response.use { body ->
                entry.openOutput().use { out ->
                    val ctx = currentCoroutineContext()
                    TransferIo.copyVerifying(
                        input = body.byteStream(),
                        output = out,
                        expectedSha256 = offer.sha256,
                        expectedSize = offer.sizeBytes,
                        isCancelled = { !ctx.isActive },
                        onProgress = onProgress
                    )
                }
            }
            return entry to measured
        } catch (e: Throwable) {
            runCatching { entry.discard() }
            // A cancelled job must end as a coroutine cancellation, not as a transfer failure.
            currentCoroutineContext().ensureActive()
            throw e
        }
    }
}
