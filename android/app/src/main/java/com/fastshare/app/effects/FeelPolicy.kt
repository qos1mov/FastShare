package com.fastshare.app.effects

import com.fastshare.app.drop.HapticCue

/** What the phone's ringer is set to; mapped from AudioManager.getRingerMode(). */
enum class RingerMode { SILENT, VIBRATE, NORMAL }

/** The moments of a hand transfer that get a tactile or audible answer. */
enum class FeelMoment { GRAB, RELEASE, LAND, ERROR }

/**
 * Which haptic and which sound a moment gets. Pure, so every rule is unit-testable.
 *
 * Rules:
 * - A haptic always plays: it is the quiet confirmation and View.performHapticFeedback
 *   already honours the system touch-feedback setting.
 * - A sound plays only in [RingerMode.NORMAL]: silent and vibrate stay silent.
 * - Reduced motion does not silence anything; it only simplifies the visuals.
 */
object FeelPolicy {
    fun hapticFor(moment: FeelMoment): HapticCue = when (moment) {
        FeelMoment.GRAB -> HapticCue.GRAB
        FeelMoment.RELEASE -> HapticCue.RELEASE
        FeelMoment.LAND -> HapticCue.GRAB
        FeelMoment.ERROR -> HapticCue.CANCEL
    }

    /** True when [moment] may play its sound with the ringer in [mode]. */
    fun playsSound(moment: FeelMoment, mode: RingerMode): Boolean = mode == RingerMode.NORMAL && moment != FeelMoment.GRAB

    /** Volume for a moment's sound, 0 when it must stay silent. */
    fun volumeFor(moment: FeelMoment, mode: RingerMode): Float = if (!playsSound(moment, mode)) {
        0f
    } else {
        when (moment) {
            FeelMoment.LAND -> 0.9f
            FeelMoment.RELEASE -> 0.6f
            FeelMoment.ERROR -> 0.5f
            FeelMoment.GRAB -> 0f
        }
    }

    /** Maps AudioManager ringer constants (0 silent, 1 vibrate, 2 normal) onto [RingerMode]. */
    fun ringerOf(audioManagerMode: Int): RingerMode = when (audioManagerMode) {
        0 -> RingerMode.SILENT
        1 -> RingerMode.VIBRATE
        else -> RingerMode.NORMAL
    }
}
