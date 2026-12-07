package com.fastshare.app.ui.gallery

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HandShareRoleTest {
    @Test
    fun aPickedPhotoSendsWhenNothingIsComing() {
        assertTrue(HandShareRole.isSender(hasPicked = true, peerCarrying = false))
    }

    @Test
    fun anIncomingPhotoWinsOverThePickedOne() {
        assertFalse(HandShareRole.isSender(hasPicked = true, peerCarrying = true))
    }

    @Test
    fun withoutAPickThePhoneReceives() {
        assertFalse(HandShareRole.isSender(hasPicked = false, peerCarrying = false))
        assertFalse(HandShareRole.isSender(hasPicked = false, peerCarrying = true))
    }
}
