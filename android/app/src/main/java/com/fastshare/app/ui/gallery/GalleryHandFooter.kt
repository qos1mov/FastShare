package com.fastshare.app.ui.gallery

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fastshare.app.R
import com.fastshare.app.camera.CameraFailure
import com.fastshare.app.core.CapabilityProfile
import com.fastshare.app.ui.components.ScreenMargin
import com.fastshare.app.ui.components.SecondaryButton

/**
 * The bottom of the gallery: the camera notice and the always-available send without gesture.
 * The send button depends only on a picked photo, never on [capability], so every phone can send.
 */
@Composable
fun GalleryHandFooter(
    notice: HandNotice,
    capability: CapabilityProfile,
    failure: CameraFailure?,
    hasPicked: Boolean,
    sending: Boolean,
    onGrant: () -> Unit,
    onOpenSettings: () -> Unit,
    onRetry: () -> Unit,
    onSend: () -> Unit
) {
    HandCameraNotice(
        notice = notice,
        capability = capability,
        failure = failure,
        onGrant = onGrant,
        onOpenSettings = onOpenSettings,
        onRetry = onRetry,
        modifier = Modifier.fillMaxWidth().padding(horizontal = ScreenMargin, vertical = 8.dp)
    )
    if (hasPicked) {
        SecondaryButton(
            text = stringResource(R.string.gallery_send_without_gesture),
            modifier = Modifier.fillMaxWidth().padding(start = ScreenMargin, end = ScreenMargin, bottom = 8.dp),
            onClick = { if (!sending) onSend() }
        )
    }
}
