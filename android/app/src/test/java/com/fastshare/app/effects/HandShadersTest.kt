package com.fastshare.app.effects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class HandShadersTest {
    @Test
    fun blurPoolReturnsNullAtZeroAndReusesPreallocatedSteps() {
        val pool = BackdropBlurPool(maxRadiusPx = 32f, steps = 8)
        assertNull(pool.forFraction(0f))
        assertNull(pool.forFraction(-0.5f))
        val mid1 = pool.forFraction(0.5f)
        val mid2 = pool.forFraction(0.5f)
        assertNotNull(mid1)
        assertEquals(mid1, mid2)
        val full = pool.forFraction(1f)
        assertNotNull(full)
        assertEquals(full, pool.forFraction(2.0f))
    }

    @Test
    fun zeroRadiusPoolAlwaysReturnsNull() {
        val pool = BackdropBlurPool(maxRadiusPx = 0f, steps = 4)
        assertNull(pool.forFraction(0f))
        assertNull(pool.forFraction(1f))
    }

    @Test
    fun ringBrushIsNullWhenDisabled() {
        assertNull(createRingBrushOrNull(enabled = false, color = androidx.compose.ui.graphics.Color.White))
    }
}
