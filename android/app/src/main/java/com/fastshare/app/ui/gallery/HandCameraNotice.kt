package com.fastshare.app.ui.gallery

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fastshare.app.R
import com.fastshare.app.camera.CameraFailure
import com.fastshare.app.core.CapabilityProfile
import com.fastshare.app.ui.components.PrimaryButton
import com.fastshare.app.ui.components.SecondaryButton
import com.fastshare.app.ui.settings.labelRes

/** What the gallery must tell the user about the camera that hand sharing needs. */
enum class HandNotice { NONE, UNSUPPORTED, FAILURE, BLOCKED, ASK }

object HandNotices {
    /** Pure for tests: an unsupported phone first, then a failed camera, then the permission. */
    fun resolve(handAvailableOnDevice: Boolean, hasCamera: Boolean, blocked: Boolean, failure: CameraFailure?): HandNotice = when {
        !handAvailableOnDevice -> HandNotice.UNSUPPORTED
        failure != null -> HandNotice.FAILURE
        !hasCamera && blocked -> HandNotice.BLOCKED
        !hasCamera -> HandNotice.ASK
        else -> HandNotice.NONE
    }
}

/** One camera notice with its one action; stateless so it is tested without a camera. */
@Composable
fun HandCameraNotice(
    notice: HandNotice,
    capability: CapabilityProfile,
    failure: CameraFailure?,
    onGrant: () -> Unit,
    onOpenSettings: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (notice == HandNotice.NONE) return
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val message = when (notice) {
            HandNotice.UNSUPPORTED -> stringResource(capability.labelRes())
            HandNotice.BLOCKED -> stringResource(R.string.hand_camera_blocked)
            HandNotice.FAILURE -> stringResource((failure ?: CameraFailure.OTHER).cameraMessageRes())
            else -> null
        }
        message?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = if (notice == HandNotice.FAILURE) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
        }
        if (notice == HandNotice.UNSUPPORTED) {
            Text(
                text = stringResource(R.string.hand_unsupported_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        when (notice) {
            HandNotice.ASK -> PrimaryButton(
                text = stringResource(R.string.hand_grant_camera),
                onClick = onGrant,
                modifier = Modifier.fillMaxWidth()
            )
            HandNotice.BLOCKED -> PrimaryButton(
                text = stringResource(R.string.hand_open_settings),
                onClick = onOpenSettings,
                modifier = Modifier.fillMaxWidth()
            )
            HandNotice.FAILURE -> SecondaryButton(
                text = stringResource(R.string.action_retry),
                onClick = onRetry,
                modifier = Modifier.fillMaxWidth()
            )
            else -> Unit
        }
    }
}

internal fun CameraFailure.cameraMessageRes(): Int = when (this) {
    CameraFailure.IN_USE -> R.string.hand_camera_in_use
    CameraFailure.DISABLED -> R.string.hand_camera_disabled
    CameraFailure.NO_CAMERA -> R.string.hand_camera_missing
    CameraFailure.MODEL -> R.string.hand_camera_model
    CameraFailure.OTHER -> R.string.hand_camera_error
}

internal tailrec fun Context.findActivityOrNull(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivityOrNull()
    else -> null
}

/** The app's own system settings page, where a permanently denied camera can be allowed. */
internal fun Context.openAppSettings() {
    val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    startActivity(intent)
}
