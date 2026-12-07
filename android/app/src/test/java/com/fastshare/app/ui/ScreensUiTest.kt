package com.fastshare.app.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.fastshare.app.R
import com.fastshare.app.camera.CameraFailure
import com.fastshare.app.core.CapabilityProfile
import com.fastshare.app.core.HandModeSupport
import com.fastshare.app.core.UnsupportedReason
import com.fastshare.app.ui.gallery.GalleryEmpty
import com.fastshare.app.ui.gallery.GalleryHandFooter
import com.fastshare.app.ui.gallery.GalleryPermissionDenied
import com.fastshare.app.ui.gallery.HandCameraNotice
import com.fastshare.app.ui.gallery.HandNotice
import com.fastshare.app.ui.gallery.HandNotices
import com.fastshare.app.ui.settings.SettingsContent
import com.fastshare.app.ui.settings.labelRes
import com.fastshare.app.ui.theme.FastShareTheme
import com.fastshare.app.ui.update.UpdateGateContent
import com.fastshare.app.ui.update.UpdateProgress
import com.fastshare.app.ui.update.gateFor
import com.fastshare.app.update.UpdateManifest
import com.fastshare.app.update.UpdateStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Compose screens rendered under Robolectric at font scale 2.0 on a 360dp-wide screen. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class, qualifiers = "w360dp-h800dp")
class ScreensUiTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun largeFont() {
        RuntimeEnvironment.setFontScale(2.0f)
    }

    private fun str(id: Int, vararg args: Any): String = rule.activity.getString(id, *args)

    private fun show(body: @Composable () -> Unit) {
        rule.setContent { FastShareTheme { body() } }
    }

    private fun assertClickablesAtLeast48dp() {
        val nodes = rule.onAllNodes(hasClickAction())
        val count = nodes.fetchSemanticsNodes().size
        assertTrue("expected at least one clickable", count > 0)
        for (i in 0 until count) {
            nodes[i].assertHeightIsAtLeast(48.dp).assertWidthIsAtLeast(48.dp)
        }
    }

    private fun manifest(mandatory: Boolean) = UpdateManifest(
        latestVersionCode = 2,
        latestVersionName = "0.2.0",
        minSupportedVersionCode = if (mandatory) 2 else 1,
        mandatory = mandatory,
        apkUrl = "https://fastshare.invalid/app.apk",
        apkSha256 = "a".repeat(64),
        signingCertSha256 = "b".repeat(64)
    )

    @Test
    fun fontScaleIsTwo() {
        var scale = 0f
        show { scale = LocalDensity.current.fontScale }
        rule.waitForIdle()
        assertEquals(2.0f, scale, 0.001f)
    }

    @Test
    fun galleryEmptyState() {
        show { GalleryEmpty(partial = true, onSelectMore = {}) }
        rule.onNodeWithText(str(R.string.gallery_empty)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.action_select_more_photos)).assertHasClickAction()
        assertClickablesAtLeast48dp()
    }

    @Test
    fun galleryPermissionDeniedState() {
        var asked = 0
        show { GalleryPermissionDenied(onGrant = { asked++ }) }
        rule.onNodeWithText(str(R.string.gallery_permission_title)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.action_grant_permission)).assertHasClickAction()
        assertClickablesAtLeast48dp()
        rule.onNodeWithText(str(R.string.action_grant_permission)).performClickCompat()
        assertEquals(1, asked)
    }

    @Test
    fun mandatoryUpdateHasNoDismissAndBackDoesNotLeave() {
        val gate = gateFor(UpdateStatus.Available(manifest(mandatory = true), required = true, installable = true))
        show {
            UpdateGateContent(
                gate = gate,
                dismissed = false,
                progress = UpdateProgress.Idle,
                onInstall = {},
                onDismiss = {},
                content = { Text("APP_CONTENT") }
            )
        }
        rule.onNodeWithText(str(R.string.update_required_title)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.update_install)).assertHasClickAction()
        rule.onNodeWithText(str(R.string.update_later)).assertDoesNotExist()
        assertClickablesAtLeast48dp()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
        assertTrue("back must not finish the activity", !rule.activity.isFinishing)
        rule.onNodeWithText(str(R.string.update_required_title)).assertIsDisplayed()
        rule.onNodeWithText("APP_CONTENT").assertDoesNotExist()
    }

    @Test
    fun optionalUpdateOffersLater() {
        val gate = gateFor(UpdateStatus.Available(manifest(mandatory = false), required = false, installable = true))
        show {
            UpdateGateContent(
                gate = gate,
                dismissed = false,
                progress = UpdateProgress.Idle,
                onInstall = {},
                onDismiss = {},
                content = { Text("APP_CONTENT") }
            )
        }
        rule.onNodeWithText(str(R.string.update_available_title)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.update_later)).assertHasClickAction()
        assertClickablesAtLeast48dp()
    }

    @Test
    fun settingsRows() {
        val profile = CapabilityProfile(HandModeSupport.DEGRADED, UnsupportedReason.NONE)
        show {
            SettingsContent(
                versionName = "0.1.0",
                versionCode = 1,
                serverUrl = "https://fastshare.invalid/",
                capability = profile,
                checking = false,
                result = UpdateStatus.UpToDate,
                onCheckUpdates = {}
            )
        }
        rule.onNodeWithText(str(R.string.settings_about)).assertExists()
        rule.onNodeWithText(str(R.string.settings_version_line, "0.1.0", 1)).assertExists()
        rule.onNodeWithText(str(R.string.settings_hand_mode)).assertExists()
        rule.onNodeWithText(str(profile.labelRes())).assertExists()
        rule.onNodeWithText(str(R.string.settings_check_updates)).assertHasClickAction()
        rule.onNodeWithText(str(R.string.update_up_to_date)).assertExists()
        assertClickablesAtLeast48dp()
    }

    @Test
    @Config(qualifiers = "uz-w360dp-h800dp")
    fun uzbekLocaleUsesUzbekStrings() {
        show { GalleryPermissionDenied(onGrant = {}) }
        rule.onNodeWithText("Rasmlarga ruxsat berish").assertHasClickAction()
        rule.onNodeWithText("Rasmlaringiz shu telefonda qoladi").assertIsDisplayed()
        assertClickablesAtLeast48dp()
    }

    private val supported = CapabilityProfile(HandModeSupport.SUPPORTED, UnsupportedReason.NONE)

    @Test
    fun handCameraUnsupportedShowsReason() {
        val profile = CapabilityProfile(HandModeSupport.UNSUPPORTED, UnsupportedReason.NO_FRONT_CAMERA)
        show { HandCameraNotice(HandNotice.UNSUPPORTED, profile, null, {}, {}, {}) }
        rule.onNodeWithText(str(profile.labelRes())).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.hand_unsupported_hint)).assertExists()
    }

    @Test
    fun handCameraAskRequestsThePermission() {
        var asked = 0
        show { HandCameraNotice(HandNotice.ASK, supported, null, { asked++ }, {}, {}) }
        rule.onNodeWithText(str(R.string.hand_grant_camera)).performClick()
        assertEquals(1, asked)
        assertClickablesAtLeast48dp()
    }

    @Test
    fun handCameraBlockedOffersSettings() {
        var opened = 0
        var asked = 0
        show { HandCameraNotice(HandNotice.BLOCKED, supported, null, { asked++ }, { opened++ }, {}) }
        rule.onNodeWithText(str(R.string.hand_camera_blocked)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.hand_open_settings)).performClick()
        assertEquals(1, opened)
        assertEquals(0, asked)
        assertClickablesAtLeast48dp()
    }

    @Test
    fun handCameraInUseShowsItsOwnMessageAndRetries() {
        var retried = 0
        show { HandCameraNotice(HandNotice.FAILURE, supported, CameraFailure.IN_USE, {}, {}, { retried++ }) }
        rule.onNodeWithText(str(R.string.hand_camera_in_use)).assertIsDisplayed()
        rule.onNodeWithText(str(R.string.action_retry)).performClick()
        assertEquals(1, retried)
        assertClickablesAtLeast48dp()
    }

    @Test
    fun sendWithoutGestureWorksForEveryHandModeSupport() {
        val profiles = HandModeSupport.values().map { support ->
            val reason = if (support == HandModeSupport.UNSUPPORTED) UnsupportedReason.NO_FRONT_CAMERA else UnsupportedReason.NONE
            CapabilityProfile(support, reason)
        }
        val current = mutableStateOf(profiles.first())
        var sent = 0
        show {
            val p = current.value
            GalleryHandFooter(
                notice = HandNotices.resolve(p.handModeAvailable, hasCamera = false, blocked = false, failure = null),
                capability = p,
                failure = null,
                hasPicked = true,
                sending = false,
                onGrant = {},
                onOpenSettings = {},
                onRetry = {},
                onSend = { sent++ }
            )
        }
        profiles.forEachIndexed { i, p ->
            rule.runOnIdle { current.value = p }
            rule.onNodeWithText(str(R.string.gallery_send_without_gesture)).assertIsDisplayed().assertHasClickAction().performClick()
            assertEquals("${p.support}", i + 1, sent)
            assertClickablesAtLeast48dp()
        }
    }

    @Test
    fun noPickedPhotoShowsNoSendButtonAndSendingIgnoresClicks() {
        val picked = mutableStateOf(false)
        var sent = 0
        show {
            GalleryHandFooter(
                notice = HandNotice.NONE,
                capability = CapabilityProfile(HandModeSupport.SUPPORTED, UnsupportedReason.NONE),
                failure = null,
                hasPicked = picked.value,
                sending = true,
                onGrant = {},
                onOpenSettings = {},
                onRetry = {},
                onSend = { sent++ }
            )
        }
        rule.onNodeWithText(str(R.string.gallery_send_without_gesture)).assertDoesNotExist()
        rule.runOnIdle { picked.value = true }
        rule.onNodeWithText(str(R.string.gallery_send_without_gesture)).performClick()
        assertEquals(0, sent)
    }
}

private fun androidx.compose.ui.test.SemanticsNodeInteraction.performClickCompat() {
    this.performClick()
}
