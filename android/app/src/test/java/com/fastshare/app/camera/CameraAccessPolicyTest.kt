package com.fastshare.app.camera

import org.junit.Assert.assertEquals
import org.junit.Test

class CameraAccessPolicyTest {
    private data class Row(val granted: Boolean, val asked: Boolean, val rationale: Boolean, val want: CameraAccess)

    @Test
    fun everyCombination() {
        val table = listOf(
            Row(granted = false, asked = false, rationale = false, want = CameraAccess.ASK),
            Row(granted = false, asked = false, rationale = true, want = CameraAccess.ASK),
            Row(granted = false, asked = true, rationale = false, want = CameraAccess.BLOCKED),
            Row(granted = false, asked = true, rationale = true, want = CameraAccess.ASK),
            Row(granted = true, asked = false, rationale = false, want = CameraAccess.GRANTED),
            Row(granted = true, asked = false, rationale = true, want = CameraAccess.GRANTED),
            Row(granted = true, asked = true, rationale = false, want = CameraAccess.GRANTED),
            Row(granted = true, asked = true, rationale = true, want = CameraAccess.GRANTED)
        )
        assertEquals(8, table.size)
        for (r in table) {
            assertEquals(r.toString(), r.want, CameraAccessPolicy.resolve(r.granted, r.asked, r.rationale))
        }
    }

    @Test
    fun revokedInSettingsAfterAGrantAsksAgain() {
        // A revoke in Settings resets the denial state, so the system dialog can show again.
        assertEquals(CameraAccess.ASK, CameraAccessPolicy.resolve(granted = false, askedBefore = true, showRationale = true))
    }
}
