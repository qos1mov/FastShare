package com.fastshare.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.ui.unit.dp
import com.fastshare.app.BuildConfig
import com.fastshare.app.R
import com.fastshare.app.appContainer
import com.fastshare.app.core.CapabilityProfile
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
        modifier = modifier,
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
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.settings), style = MaterialTheme.typography.titleLarge)

        Text(stringResource(R.string.settings_about), style = MaterialTheme.typography.titleMedium)
        Text(
            text = stringResource(R.string.settings_version_line, versionName, versionCode),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = stringResource(R.string.settings_server_line, serverUrl),
            style = MaterialTheme.typography.bodyMedium,
        )

        Text(stringResource(R.string.settings_hand_mode), style = MaterialTheme.typography.titleMedium)
        Text(
            text = stringResource(capability.labelRes()),
            style = MaterialTheme.typography.bodyMedium,
        )

        Text(stringResource(R.string.settings_updates), style = MaterialTheme.typography.titleMedium)
        Button(
            onClick = onCheckUpdates,
            enabled = !checking,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text(stringResource(R.string.settings_check_updates))
        }
        if (checking) {
            CircularProgressIndicator()
        }
        val message = when (val status = result) {
            UpdateStatus.Unknown -> null
            UpdateStatus.UpToDate -> stringResource(R.string.update_up_to_date)
            is UpdateStatus.Unreachable -> stringResource(R.string.update_check_failed)
            is UpdateStatus.Available ->
                stringResource(R.string.update_version_line, status.manifest.latestVersionName)
        }
        if (message != null) {
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }

        Text(stringResource(R.string.settings_privacy), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.settings_privacy_body), style = MaterialTheme.typography.bodyMedium)
    }
}
