package com.fastshare.app.drop

import android.os.SystemClock
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update

/**
 * A paired phone's hand left its frame carrying a photo for this phone. Until [deadline]
 * (elapsed-realtime ms) this phone receives, even when a photo is picked here.
 */
class IncomingCarry(private val clock: () -> Long = { SystemClock.elapsedRealtime() }) {
    private val until = MutableStateFlow(0L)
    val deadline: StateFlow<Long> = until

    fun mark(windowMs: Long) {
        val end = clock() + windowMs.coerceIn(0L, MAX_WINDOW_MS)
        until.update { maxOf(it, end) }
    }

    fun clear() {
        until.value = 0L
    }

    fun activeAt(nowMs: Long): Boolean = nowMs < until.value

    private companion object {
        const val MAX_WINDOW_MS = 60_000L
    }
}
