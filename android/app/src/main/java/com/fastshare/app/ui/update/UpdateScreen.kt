package com.fastshare.app.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fastshare.app.R
import com.fastshare.app.update.UpdateManifest

/** Progress of an in-app update download. */
sealed interface UpdateProgress {
    data object Idle : UpdateProgress

    data class Downloading(val fraction: Float?) : UpdateProgress

    data object Verifying : UpdateProgress

    data object AwaitingInstall : UpdateProgress

    data class Failed(val messageRes: Int) : UpdateProgress
}

/**
 * Update screen. When [onDismiss] is null the update is required (installed version below
 * the server minimum, or mandatory), so there is no way past it.
 *
 * When the update is not installable in-app (no allowlisted URL or no declared hash) the
 * screen says so instead of downloading from an untrusted host.
 */
@Composable
fun UpdateScreen(
    manifest: UpdateManifest,
    required: Boolean,
    installable: Boolean,
    progress: UpdateProgress,
    onInstall: () -> Unit,
    onDismiss: (() -> Unit)?,
    notes: String = "",
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            text = stringResource(if (required) R.string.update_required_title else R.string.update_available_title),
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            text = stringResource(R.string.update_version_line, manifest.latestVersionName),
            style = MaterialTheme.typography.bodyMedium,
        )
        if (notes.isNotBlank()) {
            Text(text = notes, style = MaterialTheme.typography.bodyMedium)
        }
        if (!installable) {
            Text(
                text = stringResource(R.string.update_manual_only),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.error,
            )
        }
        when (progress) {
            is UpdateProgress.Downloading -> {
                Text(stringResource(R.string.update_downloading), style = MaterialTheme.typography.bodyMedium)
                val fraction = progress.fraction
                if (fraction == null) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                }
            }
            UpdateProgress.Verifying ->
                Text(stringResource(R.string.update_verifying), style = MaterialTheme.typography.bodyMedium)
            UpdateProgress.AwaitingInstall ->
                Text(stringResource(R.string.update_awaiting_install), style = MaterialTheme.typography.bodyMedium)
            is UpdateProgress.Failed ->
                Text(
                    text = stringResource(progress.messageRes),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            UpdateProgress.Idle -> Unit
        }
        val busy = progress is UpdateProgress.Downloading || progress is UpdateProgress.Verifying
        if (installable) {
            Button(onClick = onInstall, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.update_install))
            }
        }
        if (onDismiss != null) {
            TextButton(onClick = onDismiss, enabled = !busy, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(stringResource(R.string.update_later))
            }
        }
        Text(
            text = stringResource(R.string.update_privacy_note),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
