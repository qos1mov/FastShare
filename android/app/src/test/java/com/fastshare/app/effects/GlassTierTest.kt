package com.fastshare.app.effects

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassTierTest {
    @Test
    fun tierFollowsTheSdkLevel() {
        // Table: sdkInt -> expected tier. 33 is Android 13, 31/32 Android 12, below that nothing.
        val cases = listOf(
            21 to GlassTier.PLAIN,
            26 to GlassTier.PLAIN,
            30 to GlassTier.PLAIN,
            31 to GlassTier.BLUR,
            32 to GlassTier.BLUR,
            33 to GlassTier.AGSL,
            34 to GlassTier.AGSL,
            36 to GlassTier.AGSL
        )
        cases.forEach { (sdk, expected) ->
            assertEquals("sdk $sdk", expected, GlassSupport.tierFor(sdk))
        }
    }

    @Test
    fun aWeakPhoneStaysPlainOnEverySdk() {
        listOf(30, 31, 33, 36).forEach { sdk ->
            assertEquals("sdk $sdk", GlassTier.PLAIN, GlassSupport.tierFor(sdk, lowTier = true))
        }
    }

    @Test
    fun onlyTheBlurTierHasABlurRadius() {
        assertEquals(0f, GlassSupport.blurRadiusDp(GlassTier.AGSL), 0f)
        assertEquals(0f, GlassSupport.blurRadiusDp(GlassTier.PLAIN), 0f)
        assertTrue(GlassSupport.blurRadiusDp(GlassTier.BLUR) > 0f)
    }

    @Test
    fun everyTierKeepsAShadowUnderThePhoto() {
        GlassTier.entries.forEach { tier ->
            assertTrue("$tier needs a shadow", GlassSupport.shadowDp(tier) > 0f)
        }
    }
}
