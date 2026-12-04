package com.fastshare.app.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

private fun facts(
    sdkInt: Int = 34,
    abis: List<String> = listOf("arm64-v8a", "armeabi-v7a"),
    ram: Long = 6_000_000_000L,
    front: Boolean = true,
    model: Boolean = true,
) = DeviceFacts(sdkInt, abis, ram, front, model)

class CapabilityProfileTest {
    @Test
    fun modernArm64DeviceIsFullySupported() {
        val p = CapabilityProfile.of(facts())
        assertEquals(HandModeSupport.SUPPORTED, p.support)
        assertEquals(UnsupportedReason.NONE, p.reason)
        assertFalse(p.useCpuDelegate)
        assertTrue(p.handModeAvailable)
    }

    @Test
    fun oldApiLevelIsUnsupported() {
        val p = CapabilityProfile.of(facts(sdkInt = 23))
        assertEquals(HandModeSupport.UNSUPPORTED, p.support)
        assertEquals(UnsupportedReason.API_TOO_OLD, p.reason)
        assertFalse(p.handModeAvailable)
    }

    @Test
    fun minSdkBoundaryIsAllowed() {
        val p = CapabilityProfile.of(facts(sdkInt = CapabilityProfile.MIN_SDK_FOR_HAND_MODE))
        assertTrue(p.handModeAvailable)
    }

    @Test
    fun oneBelowMinSdkIsRejected() {
        val p = CapabilityProfile.of(facts(sdkInt = CapabilityProfile.MIN_SDK_FOR_HAND_MODE - 1))
        assertEquals(UnsupportedReason.API_TOO_OLD, p.reason)
    }

    @Test
    fun noFrontCameraIsUnsupported() {
        val p = CapabilityProfile.of(facts(front = false))
        assertEquals(HandModeSupport.UNSUPPORTED, p.support)
        assertEquals(UnsupportedReason.NO_FRONT_CAMERA, p.reason)
    }

    @Test
    fun unknownAbiIsUnsupported() {
        val p = CapabilityProfile.of(facts(abis = listOf("mips")))
        assertEquals(HandModeSupport.UNSUPPORTED, p.support)
        assertEquals(UnsupportedReason.ABI_UNSUPPORTED, p.reason)
    }

    @Test
    fun emptyAbiListIsUnsupported() {
        val p = CapabilityProfile.of(facts(abis = emptyList()))
        assertEquals(UnsupportedReason.ABI_UNSUPPORTED, p.reason)
    }

    @Test
    fun missingModelIsUnsupported() {
        val p = CapabilityProfile.of(facts(model = false))
        assertEquals(HandModeSupport.UNSUPPORTED, p.support)
        assertEquals(UnsupportedReason.MODEL_UNAVAILABLE, p.reason)
    }

    @Test
    fun tooLittleRamIsUnsupported() {
        val p = CapabilityProfile.of(facts(ram = 900_000_000L))
        assertEquals(HandModeSupport.UNSUPPORTED, p.support)
        assertEquals(UnsupportedReason.NOT_ENOUGH_MEMORY, p.reason)
    }

    @Test
    fun ramBoundaryIsAllowedAsDegraded() {
        val p = CapabilityProfile.of(facts(ram = CapabilityProfile.MIN_RAM_BYTES))
        assertEquals(HandModeSupport.DEGRADED, p.support)
        assertTrue(p.useCpuDelegate)
    }

    @Test
    fun oneByteBelowRamMinimumIsUnsupported() {
        val p = CapabilityProfile.of(facts(ram = CapabilityProfile.MIN_RAM_BYTES - 1))
        assertEquals(UnsupportedReason.NOT_ENOUGH_MEMORY, p.reason)
    }

    @Test
    fun thirtyTwoBitOnlyDeviceRunsDegraded() {
        val p = CapabilityProfile.of(facts(abis = listOf("armeabi-v7a"), ram = 4_000_000_000L))
        assertEquals(HandModeSupport.DEGRADED, p.support)
        assertEquals(UnsupportedReason.NONE, p.reason)
        assertTrue(p.useCpuDelegate)
        assertTrue(p.handModeAvailable)
    }

    @Test
    fun arm64WithModestRamRunsDegraded() {
        val p = CapabilityProfile.of(facts(ram = 2_000_000_000L))
        assertEquals(HandModeSupport.DEGRADED, p.support)
    }

    @Test
    fun comfortableRamBoundaryIsFullySupported() {
        val p = CapabilityProfile.of(facts(ram = CapabilityProfile.COMFORTABLE_RAM_BYTES))
        assertEquals(HandModeSupport.SUPPORTED, p.support)
    }

    @Test
    fun unknownRamDoesNotBlockSupport() {
        val p = CapabilityProfile.of(facts(ram = 0L))
        assertEquals(HandModeSupport.SUPPORTED, p.support)
    }

    @Test
    fun emulatorX86_64IsSupported() {
        val p = CapabilityProfile.of(facts(abis = listOf("x86_64", "x86")))
        assertEquals(HandModeSupport.SUPPORTED, p.support)
    }

    @Test
    fun apiCheckRunsBeforeCameraAndAbiChecks() {
        val p = CapabilityProfile.of(facts(sdkInt = 21, front = false, abis = listOf("mips")))
        assertEquals(UnsupportedReason.API_TOO_OLD, p.reason)
    }
}
