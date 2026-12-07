package com.fastshare.app.ui.gallery

import androidx.lifecycle.Lifecycle
import com.fastshare.app.camera.CameraFailure

/** Lifecycle rules of the hand layer, kept pure so camera stop and held-photo withdrawal are unit-tested. */
object HandShareLifecycle {
    /** Leaving the foreground stops the camera; only a resume brings it back. */
    fun foregroundAfter(event: Lifecycle.Event, current: Boolean): Boolean = when (event) {
        Lifecycle.Event.ON_STOP -> false
        Lifecycle.Event.ON_RESUME -> true
        else -> current
    }

    /** The camera runs only when Hand Mode is available, permitted, in the foreground and not failed. */
    fun running(available: Boolean, hasCamera: Boolean, foreground: Boolean, failure: CameraFailure?): Boolean =
        available && hasCamera && foreground && failure == null

    /** A running sender whose camera stops (screen left, rotation, role switch) withdraws the held photo. */
    fun cancelHeldOnStop(wasRunning: Boolean, wasSender: Boolean): Boolean = wasRunning && wasSender
}
