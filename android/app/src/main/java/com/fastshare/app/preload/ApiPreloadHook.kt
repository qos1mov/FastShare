package com.fastshare.app.preload

import com.fastshare.app.device.DeviceSession
import com.fastshare.app.drop.PreloadHook
import com.fastshare.app.lan.LanServedParts
import com.fastshare.app.network.FastShareApi
import com.fastshare.app.network.PeerDevice
import com.fastshare.app.network.PreloadCreateRequest
import java.io.OutputStream
import java.util.Base64
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody
import okio.BufferedSink

/** Only online peers that published a public key can take a preload. */
object PreloadPeers {
    private val DECODER = Base64.getUrlDecoder()

    fun from(peers: List<PeerDevice>): List<PreloadSender.Peer> = peers
        .filter { it.online && it.publicKey != null }
        .map { PreloadSender.Peer(it.deviceId, DECODER.decode(it.publicKey)) }
}

/** [PreloadSender.Port] over the API. Called on an IO thread by [ApiPreloadHook]. */
/** [served], when given, keeps the uploaded ciphertext so paired peers can fetch it over Wi-Fi. */
class ApiPreloadSenderPort(private val api: FastShareApi, private val session: DeviceSession, private val served: LanServedParts? = null) :
    PreloadSender.Port {
    override fun create(request: PreloadCreateRequest): List<String> =
        runBlocking { session.withSession { api.createPreload(request) } }.recipients

    override fun upload(preloadId: String, part: String, size: Long, body: (OutputStream) -> Unit) {
        val content = object : RequestBody() {
            override fun contentType(): MediaType = OCTET

            override fun contentLength(): Long = size

            override fun writeTo(sink: BufferedSink) {
                val out = sink.outputStream()
                if (served == null) body(out) else served.tee(preloadId, part, out, body)
            }
        }
        runBlocking { session.withSession { api.uploadPreloadPart(preloadId, part, content) } }
    }

    override fun discard(preloadId: String) {
        runBlocking { session.withSession { api.discardPreload(preloadId) } }
    }

    private companion object {
        val OCTET = "application/octet-stream".toMediaType()
    }
}

/**
 * The real grab-time preload. No eligible peer means no preload and the photo is never opened;
 * a missing photo throws so the coordinator reports it and the held transfer carries on.
 */
class ApiPreloadHook(
    private val sender: PreloadSender,
    private val photo: (String) -> PreloadSender.Photo?,
    private val peers: () -> List<PeerDevice>,
    private val discardCall: suspend (String) -> Unit,
    private val io: CoroutineDispatcher = Dispatchers.IO
) : PreloadHook {
    override suspend fun start(photoId: String): String? = withContext(io) {
        val targets = PreloadPeers.from(peers())
        if (targets.isEmpty()) return@withContext null
        val p = photo(photoId) ?: throw IllegalStateException("photo $photoId is not available")
        sender.start(p, targets)?.preloadId
    }

    override suspend fun discard(preloadId: String) = withContext(io) { discardCall(preloadId) }
}
