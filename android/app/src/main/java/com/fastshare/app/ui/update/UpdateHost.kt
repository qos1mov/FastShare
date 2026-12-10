package com.fastshare.app.ui.update

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.fastshare.app.R
import com.fastshare.app.appContainer
import com.fastshare.app.update.ReleaseInfo
import com.fastshare.app.update.UpdateResult
import com.fastshare.app.update.UpdateStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the update dialog shows. */
sealed interface UpdateUi {
    data object Hidden : UpdateUi

    data class Offer(val release: ReleaseInfo) : UpdateUi

    data class Downloading(val release: ReleaseInfo, val fraction: Float?) : UpdateUi

    data object Verifying : UpdateUi

    data class Failed(val release: ReleaseInfo, val rejected: Boolean) : UpdateUi

    data object AwaitingInstall : UpdateUi
}

/**
 * Checks GitHub Releases when the app comes to the foreground (at most every 6 hours; failures,
 * such as being offline, are ignored) and offers a non-blocking update dialog.
 */
@Composable
fun UpdateHost() {
    val context = LocalContext.current
    val flow = remember(context) { context.appContainer.updates }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var ui by remember { mutableStateOf<UpdateUi>(UpdateUi.Hidden) }
    var checking by remember { mutableStateOf(false) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && !checking && ui == UpdateUi.Hidden && flow.due(System.currentTimeMillis())) {
                checking = true
                scope.launch {
                    val status = withContext(Dispatchers.IO) { flow.check() }
                    checking = false
                    if (status !is UpdateStatus.Unreachable) flow.markChecked(System.currentTimeMillis())
                    if (status is UpdateStatus.Available && ui == UpdateUi.Hidden) ui = UpdateUi.Offer(status.release)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    fun start(release: ReleaseInfo) {
        ui = UpdateUi.Downloading(release, null)
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                flow.downloadVerifyInstall(release) { fraction ->
                    ui = if (fraction == null) UpdateUi.Verifying else UpdateUi.Downloading(release, fraction)
                }
            }
            ui = when (result) {
                UpdateResult.AwaitingInstall -> UpdateUi.AwaitingInstall
                is UpdateResult.Failed -> UpdateUi.Failed(release, result.rejected)
            }
        }
    }

    UpdateDialog(ui, onUpdate = ::start, onDismiss = { ui = UpdateUi.Hidden })
}

@Composable
fun UpdateDialog(ui: UpdateUi, onUpdate: (ReleaseInfo) -> Unit, onDismiss: () -> Unit) {
    when (ui) {
        UpdateUi.Hidden -> Unit
        is UpdateUi.Offer -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.update_new_title)) },
            text = { Text(stringResource(R.string.update_version_line, ui.release.versionName)) },
            confirmButton = { TextButton(onClick = { onUpdate(ui.release) }) { Text(stringResource(R.string.update_action)) } },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.update_later)) } }
        )
        is UpdateUi.Downloading -> BusyDialog(R.string.update_downloading, ui.fraction)
        UpdateUi.Verifying -> BusyDialog(R.string.update_verifying, null)
        is UpdateUi.Failed -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.update_new_title)) },
            text = { Text(stringResource(if (ui.rejected) R.string.update_failed_rejected else R.string.update_failed_download)) },
            confirmButton = { TextButton(onClick = { onUpdate(ui.release) }) { Text(stringResource(R.string.update_retry)) } },
            dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.update_later)) } }
        )
        UpdateUi.AwaitingInstall -> AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.update_new_title)) },
            text = { Text(stringResource(R.string.update_awaiting_install)) },
            confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) } }
        )
    }
}

@Composable
private fun BusyDialog(textRes: Int, fraction: Float?) {
    AlertDialog(
        onDismissRequest = {},
        title = { Text(stringResource(R.string.update_new_title)) },
        text = {
            Column {
                Text(stringResource(textRes))
                if (fraction != null) {
                    LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            }
        },
        confirmButton = {}
    )
}
