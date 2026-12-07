package com.fastshare.app.camera

import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicBoolean

/** The camera binding a tracking session releases; the real one is ProcessCameraProvider.unbindAll. */
fun interface CameraBinder {
    fun unbindAll()
}

/**
 * Everything one tracking session holds. [release] unbinds the camera, closes the landmarker on the
 * analysis thread after any frame still running there, and shuts that thread down, exactly once.
 */
class TrackingResources(private val executor: ExecutorService) {
    private val released = AtomicBoolean(false)

    @Volatile
    private var binder: CameraBinder? = null

    @Volatile
    var landmarker: AutoCloseable? = null

    val isReleased: Boolean get() = released.get()

    /** A camera bound after [release] (a late provider callback) is unbound at once. */
    fun attachBinder(b: CameraBinder) {
        binder = b
        if (released.get()) {
            binder = null
            b.unbindAll()
        }
    }

    fun release() {
        if (!released.compareAndSet(false, true)) return
        binder?.unbindAll()
        binder = null
        val lm = landmarker
        landmarker = null
        executor.execute { lm?.close() }
        executor.shutdown()
    }
}
