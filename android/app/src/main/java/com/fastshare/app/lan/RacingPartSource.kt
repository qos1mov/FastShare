package com.fastshare.app.lan

import java.io.InputStream
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

/**
 * Opens one preload part from whichever source answers first: the paired peer on the LAN, or the
 * server relay.
 *
 * Both are started together and the first stream that is actually open wins; the loser is closed
 * without being read, so no byte is ever taken from two places at once. The LAN attempt is pure
 * upside: if it is refused, slow, or the peer is not on this network, the relay result is used and
 * nothing is reported to the user (silent fallback). Only when BOTH fail does the error surface,
 * and then it is the relay's error, because that is the path the app depends on.
 *
 * The ciphertext is identical on both paths and the sealed SHA-256 is verified after decryption, so
 * a wrong or truncated LAN answer can never produce a saved photo.
 */
class RacingPartSource(
    private val lan: (preloadId: String, part: LanPartProtocol.Part) -> InputStream?,
    private val relay: (preloadId: String, part: LanPartProtocol.Part) -> InputStream,
    private val onLanOutcome: (preloadId: String, used: Boolean, error: Throwable?) -> Unit = { _, _, _ -> },
    private val executor: ExecutorService = Executors.newCachedThreadPool()
) {
    /** Returns the winning stream; throws only when the relay failed too. */
    fun open(preloadId: String, part: LanPartProtocol.Part): InputStream {
        val lanTask = executor.submit(Callable { lan(preloadId, part) })
        val relayTask = executor.submit(Callable { relay(preloadId, part) })
        var lanError: Throwable? = null
        var relayError: Throwable? = null
        var lanStream: InputStream? = null
        var relayStream: InputStream? = null
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(TOTAL_TIMEOUT_MS)
        try {
            while (true) {
                if (lanTask.isDone && lanStream == null && lanError == null) {
                    // A null answer (the peer has no such part yet) counts as "the LAN cannot serve this".
                    runCatching { lanTask.get() }
                        .onSuccess { opened ->
                            if (opened != null) {
                                lanStream = opened
                            } else {
                                lanError = LanProtocolException("peer does not have the part")
                            }
                        }
                        .onFailure { lanError = it.cause ?: it }
                }
                if (relayTask.isDone && relayStream == null && relayError == null) {
                    runCatching { relayTask.get() }
                        .onSuccess { relayStream = it }
                        .onFailure { relayError = it.cause ?: it }
                }
                lanStream?.let { winner ->
                    onLanOutcome(preloadId, true, null)
                    closeLater(relayTask, relayStream)
                    return winner
                }
                // The relay is the path the app depends on: once it is open it is used at once, and a
                // LAN peer still connecting is abandoned rather than waited for.
                relayStream?.let { winner ->
                    onLanOutcome(preloadId, false, lanError)
                    closeLater(lanTask, lanStream)
                    return winner
                }
                if (lanError != null && relayError != null) {
                    onLanOutcome(preloadId, false, lanError)
                    throw relayError as Throwable
                }
                if (System.nanoTime() > deadline) {
                    relayStream?.let {
                        onLanOutcome(preloadId, false, lanError)
                        closeLater(lanTask, lanStream)
                        return it
                    }
                    onLanOutcome(preloadId, false, lanError)
                    throw relayError ?: LanProtocolException("no source answered in time")
                }
                Thread.sleep(POLL_MS)
            }
        } finally {
            lanTask.cancel(true)
        }
    }

    /** The losing stream is closed in the background: closing a socket must not delay the winner. */
    private fun closeLater(task: Future<out InputStream?>, known: InputStream?) {
        if (known != null) {
            runCatching { executor.submit { runCatching { known.close() } } }
            return
        }
        runCatching {
            executor.submit {
                runCatching { task.get(LOSER_WAIT_MS, TimeUnit.MILLISECONDS) }.getOrNull()?.let { s -> runCatching { s.close() } }
            }
        }
    }

    private companion object {
        const val POLL_MS = 5L
        const val TOTAL_TIMEOUT_MS = 10_000L
        const val LOSER_WAIT_MS = 5_000L
    }
}
