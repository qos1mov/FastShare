package com.fastshare.app.camera

enum class CameraAccess { GRANTED, ASK, BLOCKED }

/**
 * Decides what the camera button does. Android reports no rationale both before the first request
 * and after a permanent denial, so [askedBefore] tells the two apart. Pure Kotlin for tests.
 */
object CameraAccessPolicy {
    fun resolve(granted: Boolean, askedBefore: Boolean, showRationale: Boolean): CameraAccess = when {
        granted -> CameraAccess.GRANTED
        !askedBefore -> CameraAccess.ASK
        showRationale -> CameraAccess.ASK
        else -> CameraAccess.BLOCKED
    }
}
