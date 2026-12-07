package com.fastshare.app.ui.update

import com.fastshare.app.update.UpdateDecision
import com.fastshare.app.update.UpdateManifest
import com.fastshare.app.update.UpdateStatus
import com.fastshare.app.update.UpdateVerifier
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateGateTest {
    private fun manifest(latest: Long, min: Long, mandatory: Boolean) = UpdateManifest(
        latestVersionCode = latest,
        latestVersionName = "1.$latest",
        minSupportedVersionCode = min,
        mandatory = mandatory,
        apkUrl = "https://github.com/qos1mov/FastShare/releases/download/v1.$latest/app.apk",
        apkSha256 = "a".repeat(64),
        signingCertSha256 = null
    )

    /** Same mapping UpdateChecker applies, so the gate is tested from the real decision. */
    private fun statusFor(installed: Long, m: UpdateManifest): UpdateStatus = when (UpdateVerifier.decide(installed, m)) {
        UpdateDecision.UP_TO_DATE -> UpdateStatus.UpToDate
        UpdateDecision.OPTIONAL -> UpdateStatus.Available(m, required = false, installable = true)
        UpdateDecision.REQUIRED -> UpdateStatus.Available(m, required = true, installable = true)
    }

    private val offline = UpdateStatus.Unreachable(IOException("offline"))

    @Test
    fun mandatoryUpdateBlocks() {
        assertTrue(gateFor(statusFor(installed = 5, m = manifest(latest = 6, min = 1, mandatory = true))) is UpdateGate.Blocking)
    }

    @Test
    fun installedBelowMinSupportedBlocks() {
        assertTrue(gateFor(statusFor(installed = 2, m = manifest(latest = 6, min = 3, mandatory = false))) is UpdateGate.Blocking)
    }

    @Test
    fun nonMandatoryNewerReleaseAlsoBlocks() {
        assertTrue(gateFor(statusFor(installed = 5, m = manifest(latest = 6, min = 1, mandatory = false))) is UpdateGate.Blocking)
    }

    @Test
    fun failedFirstCheckFailsOpen() {
        assertEquals(UpdateGate.None, gateFor(offline))
        assertEquals(UpdateGate.None, nextGate(UpdateGate.None, offline))
    }

    @Test
    fun upToDateAndUncheckedDoNotBlock() {
        assertEquals(UpdateGate.None, gateFor(statusFor(installed = 6, m = manifest(latest = 6, min = 1, mandatory = true))))
        assertEquals(UpdateGate.None, gateFor(UpdateStatus.Unknown))
    }

    @Test
    fun goingOfflineDoesNotLiftABlock() {
        val blocked = gateFor(statusFor(installed = 5, m = manifest(latest = 6, min = 6, mandatory = true)))
        assertEquals(blocked, nextGate(blocked, offline))
        assertEquals(blocked, nextGate(blocked, UpdateStatus.Unknown))
    }

    @Test
    fun laterCheckFollowsTheServer() {
        val blocked = gateFor(statusFor(installed = 5, m = manifest(latest = 6, min = 6, mandatory = true)))
        assertEquals(UpdateGate.None, nextGate(blocked, UpdateStatus.UpToDate))
        val newer = statusFor(installed = 5, m = manifest(latest = 7, min = 7, mandatory = true))
        assertEquals(gateFor(newer), nextGate(UpdateGate.None, newer))
    }
}
