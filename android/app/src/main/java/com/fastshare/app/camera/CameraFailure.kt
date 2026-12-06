package com.fastshare.app.camera

import androidx.camera.core.CameraState

/** Why Hand Mode could not use the camera; each kind has its own message. */
enum class CameraFailure { IN_USE, DISABLED, NO_CAMERA, MODEL, OTHER }

class CameraFailureException(val kind: CameraFailure, cause: Throwable? = null) : Exception(kind.name, cause)

object CameraFailures {
    /**
     * Maps a CameraX state error. Returns null for errors CameraX retries on its own
     * (ERROR_OTHER_RECOVERABLE_ERROR), so the camera is not stopped for them.
     */
    fun fromStateError(code: Int): CameraFailure? = when (code) {
        CameraState.ERROR_OTHER_RECOVERABLE_ERROR -> null
        CameraState.ERROR_CAMERA_IN_USE, CameraState.ERROR_MAX_CAMERAS_IN_USE -> CameraFailure.IN_USE
        CameraState.ERROR_CAMERA_DISABLED, CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED -> CameraFailure.DISABLED
        else -> CameraFailure.OTHER
    }

    fun classify(error: Throwable): CameraFailure = generateSequence(error) { it.cause }
        .filterIsInstance<CameraFailureException>()
        .firstOrNull()?.kind ?: CameraFailure.OTHER
}
