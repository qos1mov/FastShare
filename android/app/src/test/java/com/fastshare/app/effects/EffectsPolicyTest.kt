package com.fastshare.app.effects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectsPolicyTest {
    @Test
    fun reducedMotionDisablesAllHeavyAndAnimatedEffects() {
        listOf(26, 31, 33, 36).forEach { sdk ->
            val p = EffectsPolicy.profileFor(sdk, lowTierDevice = false, reducedMotion = true)
            assertEquals(EffectsTier.MINIMAL, p.tier)
            assertFalse(p.enableBlur)
            assertFalse(p.enableShader)
            assertFalse(p.enableTrails)
            assertFalse(p.enableRing)
            assertFalse(p.enableBackdropDim)
            assertEquals(0, p.maxGhosts)
            assertEquals(0f, p.blurRadiusDp, 0f)
        }
    }

    @Test
    fun slowOrLowTierPhoneAutomaticallyDisablesHeavyEffects() {
        for (sdk in listOf(28, 31, 33, 36)) {
            val lowTier = EffectsPolicy.profileFor(sdk, lowTierDevice = true, reducedMotion = false)
            val slowFrames = EffectsPolicy.profileFor(sdk, lowTierDevice = false, reducedMotion = false, slowFramesDetected = true)
            for (p in listOf(lowTier, slowFrames)) {
                assertEquals(EffectsTier.REDUCED_FX, p.tier)
                assertFalse("blur must be off on slow phone", p.enableBlur)
                assertFalse("shader must be off on slow phone", p.enableShader)
                assertFalse("trails must be off on slow phone", p.enableTrails)
                assertEquals(0, p.maxGhosts)
                assertEquals(0f, p.blurRadiusDp, 0f)
                assertTrue("dim scrim stays enabled", p.enableBackdropDim)
            }
        }
    }

    @Test
    fun capablePhoneEnablesBlurAndShaderBySdk() {
        val agsl = EffectsPolicy.profileFor(33, lowTierDevice = false, reducedMotion = false)
        assertEquals(EffectsTier.FULL, agsl.tier)
        assertTrue(agsl.enableBlur && agsl.enableShader && agsl.enableTrails && agsl.enableRing)
        assertTrue(agsl.blurRadiusDp > 0f && agsl.maxGhosts > 0)

        val blurOnly = EffectsPolicy.profileFor(31, lowTierDevice = false, reducedMotion = false)
        assertEquals(EffectsTier.FULL, blurOnly.tier)
        assertTrue(blurOnly.enableBlur && !blurOnly.enableShader && blurOnly.enableTrails)

        val older = EffectsPolicy.profileFor(28, lowTierDevice = false, reducedMotion = false)
        assertFalse(older.enableBlur)
        assertFalse(older.enableShader)
        assertTrue(older.enableTrails)
    }

    @Test
    fun frameBudgetMonitorLatchesOnlyOnSustainedSlowFrames() {
        val mon = FrameBudgetMonitor(slowFrameMs = 25f, windowSize = 8, slowCountThreshold = 5)
        // Normal 60Hz frames + occasional single hitch must not trip slow mode.
        repeat(10) { assertFalse(mon.recordFrame(16.6f)) }
        assertFalse(mon.recordFrame(40f))
        assertFalse(mon.recordFrame(40f))
        repeat(6) { assertFalse(mon.recordFrame(16.6f)) }
        // Lifecycle stalls (>250ms) are ignored.
        repeat(5) { assertFalse(mon.recordFrame(500f)) }
        // Sustained slow frames trip slow mode.
        repeat(4) { mon.recordFrame(32f) }
        assertTrue(mon.recordFrame(32f))
        mon.reset()
        assertFalse(mon.isSlow)
    }
}
