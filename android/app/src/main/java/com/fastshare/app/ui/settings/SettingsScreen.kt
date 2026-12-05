package com.fastshare.app.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fastshare.app.BuildConfig
import com.fastshare.app.R
import com.fastshare.app.appContainer
import com.fastshare.app.core.CapabilityProfile
import com.fastshare.app.ui.components.Measure
import com.fastshare.app.ui.components.ScreenHeader
import com.fastshare.app.ui.components.SecondaryButton
import com.fastshare.app.ui.components.Section
import com.fastshare.app.ui.theme.Timeless
import com.fastshare.app.update.UpdateStatus
import kotlinx.coroutines.launch

/**
 * Settings: app identity, the capability of this device for Hand Mode and a manual
 * update check. Nothing here is a placeholder; every line is read from the app.
 */
@Composable
fun SettingsScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val container = remember(context) { context.appContainer }
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<UpdateStatus>(UpdateStatus.Unknown) }

    SettingsContent(
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE,
        serverUrl = BuildConfig.API_BASE_URL,
        capability = container.capability,
        checking = checking,
        result = result,
        onCheckUpdates = {
            checking = true
            scope.launch {
                try {
                    result = container.updateChecker().check()
                } finally {
                    checking = false
                }
            }
        },
        modifier = modifier
    )
}

/** Settings rows from plain values, so they can be rendered without the app container. */
@Composable
fun SettingsContent(
    versionName: String,
    versionCode: Int,
    serverUrl: String,
    capability: CapabilityProfile,
    checking: Boolean,
    result: UpdateStatus,
    onCheckUpdates: () -> Unit,
    modifier: Modifier = Modifier
) {
    val message = when (val status = result) {
        UpdateStatus.Unknown -> null
        UpdateStatus.UpToDate -> stringResource(R.string.update_up_to_date)
        is UpdateStatus.Unreachable -> stringResource(R.string.update_check_failed)
        is UpdateStatus.Available ->
            stringResource(R.string.update_version_line, status.manifest.latestVersionName)
    }
    val messageColor = when (result) {
        UpdateStatus.UpToDate -> Timeless.Success
        is UpdateStatus.Unreachable -> MaterialTheme.colorScheme.error
        is UpdateStatus.Available -> Timeless.Info
        UpdateStatus.Unknown -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(modifier = modifier.fillMaxSize()) {
        ScreenHeader(stringResource(R.string.settings))
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            Measure {
                Column {
                    Section(stringResource(R.string.settings_about)) {
                        Detail(stringResource(R.string.settings_version_line, versionName, versionCode))
                        Detail(stringResource(R.string.settings_server_line, serverUrl))
                    }
                    Section(stringResource(R.string.settings_hand_mode)) {
                        Detail(stringResource(capability.labelRes()))
                    }
                    Section(stringResource(R.string.settings_updates)) {
                        SecondaryButton(
                            text = stringResource(R.string.settings_check_updates),
                            onClick = onCheckUpdates,
                            enabled = !checking,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (checking) {
                            CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        }
                        if (message != null) {
                            Text(
                                message,
                                style = MaterialTheme.typography.bodyMedium,
                                color = messageColor,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                            )
                        }
                    }
                    Section(stringResource(R.string.settings_privacy)) {
                        Detail(stringResource(R.string.settings_privacy_body))
                    }
                }
            }
        }
    }
}

@Composable
private fun Detail(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
