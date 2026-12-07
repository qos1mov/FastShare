package com.fastshare.app.ui.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.fastshare.app.R
import com.fastshare.app.ui.components.ContentMaxWidth
import com.fastshare.app.ui.components.PrimaryButton
import com.fastshare.app.ui.components.QuietButton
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
    modifier: Modifier = Modifier,
    notes: String = ""
) {
    // This screen replaces the whole app, so it handles the system bar insets itself.
    Box(modifier.fillMaxSize().safeDrawingPadding(), contentAlignment = Alignment.TopCenter) {
        Column(
            modifier = Modifier
                .widthIn(max = ContentMaxWidth)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp, vertical = 48.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                text = stringResource(if (required) R.string.update_required_title else R.string.update_available_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.semantics { heading() }
            )
            Text(
                text = stringResource(R.string.update_version_line, manifest.latestVersionName),
                style = MaterialTheme.typography.bodyMedium
            )
            if (notes.isNotBlank()) {
                Text(text = notes, style = MaterialTheme.typography.bodyMedium)
            }
            if (!installable) {
                Text(
                    text = stringResource(R.string.update_manual_only),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error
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
                        color = MaterialTheme.colorScheme.error
                    )
                UpdateProgress.Idle -> Unit
            }
            val busy = progress is UpdateProgress.Downloading || progress is UpdateProgress.Verifying
            if (installable) {
                PrimaryButton(
                    text = stringResource(R.string.update_install),
                    onClick = onInstall,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (onDismiss != null) {
                QuietButton(
                    text = stringResource(R.string.update_later),
                    onClick = onDismiss,
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text(
                text = stringResource(R.string.update_privacy_note),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
