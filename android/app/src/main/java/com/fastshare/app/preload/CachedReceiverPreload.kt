package com.fastshare.app.preload

import com.fastshare.app.drop.PreloadDrop
import com.fastshare.app.drop.ReceiverPreload
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Palm-open on the receiver: the newest fully downloaded preload is claimed, decrypted and
 * verified by [PreloadReceiver.onDrop]. Anything before the claim falls back to the held
 * transfer; anything after it is a boomerang, because the key was already released.
 */
class CachedReceiverPreload(
    private val cache: PreloadCache,
    private val receiver: () -> PreloadReceiver,
    private val io: CoroutineDispatcher = Dispatchers.IO
) : ReceiverPreload {
    override suspend fun drop(): PreloadDrop = withContext(io) {
        val id = cache.latestComplete() ?: return@withContext PreloadDrop.Fallback(null)
        val r = try {
            receiver()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext PreloadDrop.Fallback(e)
        }
        try {
            when (val o = r.onDrop(id)) {
                is PreloadReceiver.Outcome.Saved -> PreloadDrop.Saved(o.location)
                PreloadReceiver.Outcome.Failed -> PreloadDrop.Failed(PreloadVerificationException())
                PreloadReceiver.Outcome.NotPreloaded -> PreloadDrop.Fallback(null)
                is PreloadReceiver.Outcome.NotClaimed -> PreloadDrop.Fallback(o.error)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            PreloadDrop.Failed(e)
        }
    }
}

/** The claimed preload did not decrypt or its SHA-256 did not match; nothing was saved. */
class PreloadVerificationException : java.security.GeneralSecurityException("preload failed verification")
