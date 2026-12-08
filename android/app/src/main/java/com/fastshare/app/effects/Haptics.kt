package com.fastshare.app.effects

import android.content.Context
import android.media.AudioManager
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

/**
 * The tactile and audible answer for [moment]. The haptic always plays; the sound only when
 * [FeelPolicy] allows it for the current ringer mode, so silent and vibrate stay silent.
 * The tone is synthesised by the view's own click sound, so no audio asset is needed.
 */
fun performFeel(view: View, moment: FeelMoment) {
    performHaptic(view, FeelPolicy.hapticFor(moment))
    val audio = view.context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
    val mode = FeelPolicy.ringerOf(audio.ringerMode)
    val volume = FeelPolicy.volumeFor(moment, mode)
    if (volume <= 0f) return
    val effect = when (moment) {
        FeelMoment.LAND -> AudioManager.FX_KEY_CLICK
        FeelMoment.RELEASE -> AudioManager.FX_KEYPRESS_STANDARD
        else -> AudioManager.FX_KEYPRESS_DELETE
    }
    audio.playSoundEffect(effect, volume)
}
