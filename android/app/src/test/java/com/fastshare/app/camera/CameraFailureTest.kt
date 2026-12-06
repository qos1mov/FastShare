package com.fastshare.app.camera

import androidx.camera.core.CameraState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CameraFailureTest {
    @Test
    fun stateErrorsMapToKinds() {
        val table = mapOf(
            CameraState.ERROR_CAMERA_IN_USE to CameraFailure.IN_USE,
            CameraState.ERROR_MAX_CAMERAS_IN_USE to CameraFailure.IN_USE,
            CameraState.ERROR_CAMERA_DISABLED to CameraFailure.DISABLED,
            CameraState.ERROR_DO_NOT_DISTURB_MODE_ENABLED to CameraFailure.DISABLED,
            CameraState.ERROR_CAMERA_FATAL_ERROR to CameraFailure.OTHER,
            CameraState.ERROR_STREAM_CONFIG to CameraFailure.OTHER
        )
        for ((code, want) in table) assertEquals("code $code", want, CameraFailures.fromStateError(code))
    }

    @Test
    fun recoverableErrorDoesNotStopTheCamera() {
        assertNull(CameraFailures.fromStateError(CameraState.ERROR_OTHER_RECOVERABLE_ERROR))
    }

    @Test
    fun classifyFindsAWrappedKindAndDefaultsToOther() {
        assertEquals(
            CameraFailure.MODEL,
            CameraFailures.classify(CameraFailureException(CameraFailure.MODEL, IllegalStateException("gpu")))
        )
        assertEquals(CameraFailure.NO_CAMERA, CameraFailures.classify(RuntimeException(CameraFailureException(CameraFailure.NO_CAMERA))))
        assertEquals(CameraFailure.OTHER, CameraFailures.classify(IllegalStateException("boom")))
    }
}
