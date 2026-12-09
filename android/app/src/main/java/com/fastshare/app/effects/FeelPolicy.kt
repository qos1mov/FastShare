package com.fastshare.app.effects

import com.fastshare.app.drop.HapticCue

/** What the phone's ringer is set to; mapped from AudioManager.getRingerMode(). */
enum class RingerMode { SILENT, VIBRATE, NORMAL }

/** The moments of a hand transfer that get a tactile or audible answer. */
enum class FeelMoment { PRIME, GRAB, RELEASE, LAND, ERROR }

/**
 * Which haptic and which sound a moment gets. Pure, so every rule is unit-testable.
 *
 * Rules:
 * - A haptic always plays: it is the quiet confirmation and View.performHapticFeedback
 *   already honours the system touch-feedback setting.
 * - [FeelMoment.PRIME] (fist closing) is tactile-only (light haptic, no sound).
 * - [FeelMoment.GRAB], [FeelMoment.RELEASE], [FeelMoment.LAND] and [FeelMoment.ERROR] play their
 *   preloaded short sound only in [RingerMode.NORMAL]: silent and vibrate stay silent.
 * - Reduced motion does not silence anything; it only simplifies the visuals.
 */
object FeelPolicy {
    fun hapticFor(moment: FeelMoment): HapticCue = when (moment) {
        FeelMoment.PRIME -> HapticCue.PRIME
        FeelMoment.GRAB -> HapticCue.GRAB
        FeelMoment.RELEASE -> HapticCue.RELEASE
        FeelMoment.LAND -> HapticCue.LAND
        FeelMoment.ERROR -> HapticCue.CANCEL
    }

    /** True when [moment] may play its sound with the ringer in [mode]. */
    fun playsSound(moment: FeelMoment, mode: RingerMode): Boolean = mode == RingerMode.NORMAL && moment != FeelMoment.PRIME

    /** Volume for a moment's sound, 0 when it must stay silent. */
    fun volumeFor(moment: FeelMoment, mode: RingerMode): Float = if (!playsSound(moment, mode)) {
        0f
    } else {
        when (moment) {
            FeelMoment.LAND -> 0.9f
            FeelMoment.RELEASE -> 0.75f
            FeelMoment.GRAB -> 0.65f
            FeelMoment.ERROR -> 0.55f
            FeelMoment.PRIME -> 0f
        }
    }

    /** Maps AudioManager ringer constants (0 silent, 1 vibrate, 2 normal) onto [RingerMode]. */
    fun ringerOf(audioManagerMode: Int): RingerMode = when (audioManagerMode) {
        0 -> RingerMode.SILENT
        1 -> RingerMode.VIBRATE
        else -> RingerMode.NORMAL
    }
}
