package com.fastshare.app.ui.update

import com.fastshare.app.update.UpdateDecision
import com.fastshare.app.update.UpdateManifest
import com.fastshare.app.update.UpdateStatus
import com.fastshare.app.update.UpdateVerifier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class UpdateGateTest {
    private fun manifest(latest: Long, min: Long, mandatory: Boolean) = UpdateManifest(
        latestVersionCode = latest,
        latestVersionName = "1.$latest",
        minSupportedVersionCode = min,
        mandatory = mandatory,
        apkUrl = "https://github.com/qos1mov/FastShare/releases/download/v1.$latest/app.apk",
        apkSha256 = "a".repeat(64),
        signingCertSha256 = null,
    )

    /** Same mapping UpdateChecker applies, so the gate is tested from the real decision. */
    private fun statusFor(installed: Long, m: UpdateManifest): UpdateStatus = when (UpdateVerifier.decide(installed, m)) {
        UpdateDecision.UP_TO_DATE -> UpdateStatus.UpToDate
        UpdateDecision.OPTIONAL -> UpdateStatus.Available(m, required = false, installable = true)
        UpdateDecision.REQUIRED -> UpdateStatus.Available(m, required = true, installable = true)
    }

    @Test
    fun mandatoryUpdateBlocksWithNoDismissAction() {
        val gate = gateFor(statusFor(installed = 5, m = manifest(latest = 6, min = 1, mandatory = true)))
        assertTrue(gate is UpdateGate.Blocking)
        assertFalse(gate.dismissible)
        assertNull(dismissActionFor(gate) {})
    }

    @Test
    fun installedBelowMinSupportedBlocksEvenWhenNotMandatory() {
        val gate = gateFor(statusFor(installed = 2, m = manifest(latest = 6, min = 3, mandatory = false)))
        assertTrue(gate is UpdateGate.Blocking)
        assertNull(dismissActionFor(gate) {})
    }

    @Test
    fun optionalUpdateCanBeDismissed() {
        val gate = gateFor(statusFor(installed = 5, m = manifest(latest = 6, min = 1, mandatory = false)))
        assertTrue(gate is UpdateGate.Optional)
        assertTrue(gate.dismissible)
        assertNotNull(dismissActionFor(gate) {})
    }

    @Test
    fun failedCheckFailsOpen() {
        assertEquals(UpdateGate.None, gateFor(UpdateStatus.Unreachable(IOException("offline"))))
    }

    @Test
    fun upToDateAndUncheckedDoNotBlock() {
        assertEquals(UpdateGate.None, gateFor(statusFor(installed = 6, m = manifest(latest = 6, min = 1, mandatory = true))))
        assertEquals(UpdateGate.None, gateFor(UpdateStatus.Unknown))
    }
}
