package com.fastshare.app.effects

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShaderWarmupTest {
    @Test
    fun warmsExactlyOnce() {
        val w = ShaderWarmup()
        assertFalse(w.warmed)
        assertTrue(w.shouldWarm())
        assertTrue(w.warmed)
        assertFalse(w.shouldWarm())
        assertFalse(w.shouldWarm())
    }
}
