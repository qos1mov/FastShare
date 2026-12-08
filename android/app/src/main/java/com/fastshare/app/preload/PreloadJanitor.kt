package com.fastshare.app.preload

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Runs the preload TTL purge while the app is in the foreground, so a copy nobody claimed or
 * discarded is gone at most [periodMs] after its TTL. Started in onStart, stopped in onStop;
 * a process restart is covered by PreloadCache.purgeAll. Errors are reported, never dropped,
 * and the loop keeps going. Called from the main thread.
 */
class PreloadJanitor(
    private val scope: CoroutineScope,
    private val purge: () -> Int,
    private val onError: (Throwable) -> Unit,
    private val periodMs: Long = DEFAULT_PERIOD_MS
) {
    private var job: Job? = null

    val running: Boolean get() = job?.isActive == true

    fun start() {
        if (running) return
        job = scope.launch {
            while (isActive) {
                try {
                    purge()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError(e)
                }
                delay(periodMs)
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }

    companion object {
        const val DEFAULT_PERIOD_MS = 10_000L
    }
}
