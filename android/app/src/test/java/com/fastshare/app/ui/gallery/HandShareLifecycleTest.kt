package com.fastshare.app.ui.gallery

import androidx.lifecycle.Lifecycle
import com.fastshare.app.camera.CameraFailure
import org.junit.Assert.assertEquals
import org.junit.Test

class HandShareLifecycleTest {
    @Test
    fun onlyStopAndResumeChangeTheForeground() {
        for (event in Lifecycle.Event.values()) {
            for (current in listOf(true, false)) {
                val expected = when (event) {
                    Lifecycle.Event.ON_STOP -> false
                    Lifecycle.Event.ON_RESUME -> true
                    else -> current
                }
                assertEquals("$event from $current", expected, HandShareLifecycle.foregroundAfter(event, current))
            }
        }
    }

    @Test
    fun stopThenStartDoesNotRestartTheCamera() {
        var fg = true
        for (event in listOf(Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP, Lifecycle.Event.ON_START)) {
            fg = HandShareLifecycle.foregroundAfter(event, fg)
        }
        assertEquals(false, fg)
        assertEquals(true, HandShareLifecycle.foregroundAfter(Lifecycle.Event.ON_RESUME, fg))
    }

    @Test
    fun cameraRunsOnlyWhenEveryConditionHolds() {
        val failures = listOf<CameraFailure?>(null) + CameraFailure.values().toList()
        for (available in listOf(true, false)) {
            for (hasCamera in listOf(true, false)) {
                for (foreground in listOf(true, false)) {
                    for (failure in failures) {
                        val expected = available && hasCamera && foreground && failure == null
                        assertEquals(
                            "available=$available camera=$hasCamera fg=$foreground failure=$failure",
                            expected,
                            HandShareLifecycle.running(available, hasCamera, foreground, failure)
                        )
                    }
                }
            }
        }
    }

    @Test
    fun onlyARunningSenderWithdrawsTheHeldPhotoOnStop() {
        assertEquals(true, HandShareLifecycle.cancelHeldOnStop(wasRunning = true, wasSender = true))
        assertEquals(false, HandShareLifecycle.cancelHeldOnStop(wasRunning = true, wasSender = false))
        assertEquals(false, HandShareLifecycle.cancelHeldOnStop(wasRunning = false, wasSender = true))
        assertEquals(false, HandShareLifecycle.cancelHeldOnStop(wasRunning = false, wasSender = false))
    }
}
