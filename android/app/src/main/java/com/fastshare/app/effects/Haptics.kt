package com.fastshare.app.effects

import android.os.Build
import android.view.HapticFeedbackConstants
import android.view.View
import com.fastshare.app.drop.HapticCue

/** Plays a short system haptic for [cue]. View.performHapticFeedback needs no permission and honours the touch-feedback setting. */
fun performHaptic(view: View, cue: HapticCue) {
    val constant = when (cue) {
        HapticCue.NONE -> return
        HapticCue.GRAB -> HapticFeedbackConstants.CONTEXT_CLICK
        HapticCue.RELEASE ->
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.LONG_PRESS
        HapticCue.CANCEL ->
            if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.KEYBOARD_TAP
    }
    view.performHapticFeedback(constant)
}

/** The landing thud on the receiver. */
fun performLandingThud(view: View) {
    view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
}
