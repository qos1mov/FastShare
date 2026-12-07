package com.fastshare.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class NavToggleTest {
    @Test
    fun galleryOpensDevices() = assertEquals(Screen.Devices, toggleTarget(Screen.Gallery.route))

    @Test
    fun devicesOpensGallery() = assertEquals(Screen.Gallery, toggleTarget(Screen.Devices.route))

    @Test
    fun beforeTheFirstScreenTheSwitchOpensDevices() {
        assertEquals(Screen.Devices, toggleTarget(null))
        assertEquals(Screen.Devices, toggleTarget("settings"))
    }
}
