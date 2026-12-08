package com.fastshare.app.preload

import java.io.InputStream
import kotlinx.coroutines.runBlocking

/**
 * Bridges the blocking [PreloadReceiver.Port] to suspend API calls. [PreloadInbox] already
 * calls the receiver on an IO dispatcher, so blocking here never touches the main thread.
 * Errors propagate unchanged.
 */
class SuspendPreloadPort(
    private val open: suspend (preloadId: String, part: String) -> InputStream,
    private val claimCall: suspend (preloadId: String) -> PreloadReceiver.Claimed,
    private val report: suspend (preloadId: String, saved: Boolean) -> Unit
) : PreloadReceiver.Port {
    override fun openPart(preloadId: String, part: String): InputStream = runBlocking { open(preloadId, part) }

    override fun claim(preloadId: String): PreloadReceiver.Claimed = runBlocking { claimCall(preloadId) }

    override fun reportResult(preloadId: String, saved: Boolean) = runBlocking { report(preloadId, saved) }
}
