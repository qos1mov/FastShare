package com.fastshare.app.effects

import com.fastshare.app.drop.HapticCue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeelPolicyTest {
    @Test
    fun everyMomentHasItsOwnHaptic() {
        val table = listOf(
            FeelMoment.PRIME to HapticCue.PRIME,
            FeelMoment.GRAB to HapticCue.GRAB,
            FeelMoment.RELEASE to HapticCue.RELEASE,
            FeelMoment.LAND to HapticCue.LAND,
            FeelMoment.ERROR to HapticCue.CANCEL
        )
        table.forEach { (moment, cue) -> assertEquals(cue, FeelPolicy.hapticFor(moment)) }
        FeelMoment.entries.forEach { assertTrue(FeelPolicy.hapticFor(it) != HapticCue.NONE) }
    }

    @Test
    fun silentAndVibrateNeverPlayASound() {
        listOf(RingerMode.SILENT, RingerMode.VIBRATE).forEach { mode ->
            FeelMoment.entries.forEach { moment ->
                assertFalse("$moment in $mode", FeelPolicy.playsSound(moment, mode))
                assertEquals(0f, FeelPolicy.volumeFor(moment, mode), 0f)
            }
        }
    }

    @Test
    fun normalRingerPlaysSoundForGrabReleaseLandAndErrorNotPrime() {
        assertFalse(FeelPolicy.playsSound(FeelMoment.PRIME, RingerMode.NORMAL))
        assertEquals(0f, FeelPolicy.volumeFor(FeelMoment.PRIME, RingerMode.NORMAL), 0f)
        assertTrue(FeelPolicy.playsSound(FeelMoment.GRAB, RingerMode.NORMAL))
        assertTrue(FeelPolicy.playsSound(FeelMoment.RELEASE, RingerMode.NORMAL))
        assertTrue(FeelPolicy.playsSound(FeelMoment.LAND, RingerMode.NORMAL))
        assertTrue(FeelPolicy.playsSound(FeelMoment.ERROR, RingerMode.NORMAL))
    }

    @Test
    fun volumesAreOrderedAndWithinUnitRange() {
        val land = FeelPolicy.volumeFor(FeelMoment.LAND, RingerMode.NORMAL)
        val release = FeelPolicy.volumeFor(FeelMoment.RELEASE, RingerMode.NORMAL)
        val grab = FeelPolicy.volumeFor(FeelMoment.GRAB, RingerMode.NORMAL)
        val error = FeelPolicy.volumeFor(FeelMoment.ERROR, RingerMode.NORMAL)
        assertTrue(land >= release && release >= grab && grab >= error && error > 0f)
        assertTrue(land <= 1f)
    }

    @Test
    fun ringerConstantsMapOntoTheThreeModes() {
        assertEquals(RingerMode.SILENT, FeelPolicy.ringerOf(0))
        assertEquals(RingerMode.VIBRATE, FeelPolicy.ringerOf(1))
        assertEquals(RingerMode.NORMAL, FeelPolicy.ringerOf(2))
        assertEquals(RingerMode.NORMAL, FeelPolicy.ringerOf(7))
    }
}
