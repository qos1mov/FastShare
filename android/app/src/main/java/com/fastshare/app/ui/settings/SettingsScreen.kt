package com.fastshare.app.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
            text = stringResource(R.string.settings_version_line, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            text = stringResource(R.string.settings_server_line, BuildConfig.API_BASE_URL),
            style = MaterialTheme.typography.bodyMedium,
        )

        Text(stringResource(R.string.settings_hand_mode), style = MaterialTheme.typography.titleMedium)
        Text(
            text = stringResource(container.capability.labelRes()),
            style = MaterialTheme.typography.bodyMedium,
        )

        Text(stringResource(R.string.settings_updates), style = MaterialTheme.typography.titleMedium)
        Button(
            onClick = {
                checking = true
                scope.launch {
                    result = container.updateChecker().check()
                    checking = false
                }
            },
            enabled = !checking,
            modifier = Modifier.fillMaxWidth(),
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
