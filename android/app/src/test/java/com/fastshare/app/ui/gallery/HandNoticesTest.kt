package com.fastshare.app.ui.gallery

import com.fastshare.app.camera.CameraFailure
import org.junit.Assert.assertEquals
import org.junit.Test

class HandNoticesTest {
    @Test
    fun unsupportedPhoneWinsOverEverything() {
        assertEquals(HandNotice.UNSUPPORTED, HandNotices.resolve(false, false, true, CameraFailure.IN_USE))
    }

    @Test
    fun aFailedCameraIsShownBeforeThePermission() {
        assertEquals(HandNotice.FAILURE, HandNotices.resolve(true, true, false, CameraFailure.MODEL))
        assertEquals(HandNotice.FAILURE, HandNotices.resolve(true, false, true, CameraFailure.OTHER))
    }

    @Test
    fun permanentlyDeniedCameraOffersSettingsNotTheDialog() {
        assertEquals(HandNotice.BLOCKED, HandNotices.resolve(true, false, true, null))
        assertEquals(HandNotice.ASK, HandNotices.resolve(true, false, false, null))
    }

    @Test
    fun aGrantedWorkingCameraNeedsNoNotice() {
        assertEquals(HandNotice.NONE, HandNotices.resolve(true, true, false, null))
        assertEquals(HandNotice.NONE, HandNotices.resolve(true, true, true, null))
    }
}
