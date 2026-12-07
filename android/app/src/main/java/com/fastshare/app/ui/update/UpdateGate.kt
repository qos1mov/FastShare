package com.fastshare.app.ui.update

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.fastshare.app.appContainer
import com.fastshare.app.update.UpdateStatus
import kotlinx.coroutines.launch

/** What the app does with the result of an update check. */
sealed interface UpdateGate {
    /** A newer release exists: the app stays behind the update screen until it is installed. */
    data class Blocking(val update: UpdateStatus.Available) : UpdateGate

    /** Up to date, not checked yet, or the server was unreachable on the first check. */
    data object None : UpdateGate
}

/** Every newer release blocks; a failed check never blocks a phone that was not blocked (fail open). */
fun gateFor(status: UpdateStatus): UpdateGate = when (status) {
    is UpdateStatus.Available -> UpdateGate.Blocking(status)
    UpdateStatus.UpToDate, UpdateStatus.Unknown, is UpdateStatus.Unreachable -> UpdateGate.None
}

/** A later check that cannot reach the server keeps the gate as it was, so a block is not lifted offline. */
fun nextGate(current: UpdateGate, status: UpdateStatus): UpdateGate = when (status) {
    UpdateStatus.Unknown, is UpdateStatus.Unreachable -> current
    else -> gateFor(status)
}

/**
 * Checks for an update every time the app comes to the foreground. A newer release replaces
 * the whole app with [UpdateScreen]: no dismiss control, and back is consumed.
 */
@Composable
fun UpdateGateHost(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val container = remember(context) { context.appContainer }
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    var gate by remember { mutableStateOf<UpdateGate>(UpdateGate.None) }
    var progress by remember { mutableStateOf<UpdateProgress>(UpdateProgress.Idle) }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch { gate = nextGate(gate, container.updateChecker().check()) }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    UpdateGateContent(
        gate = gate,
        progress = progress,
        onInstall = { update ->
            scope.launch {
                progress = UpdateProgress.Downloading(null)
                progress = container.updates.downloadVerifyInstall(update.manifest) { fraction ->
                    progress = if (fraction == null) UpdateProgress.Verifying else UpdateProgress.Downloading(fraction)
                }
            }
        },
        content = content
    )
}

/** Renders the gate. A blocking gate shows [UpdateScreen] without a dismiss action and consumes back. */
@Composable
fun UpdateGateContent(
    gate: UpdateGate,
    progress: UpdateProgress,
    onInstall: (UpdateStatus.Available) -> Unit,
    content: @Composable () -> Unit
) {
    val update = (gate as? UpdateGate.Blocking)?.update
    if (update == null) {
        content()
        return
    }
    // There is no way back into the app until the update is installed.
    BackHandler(enabled = true) {}
    UpdateScreen(
        manifest = update.manifest,
        required = true,
        installable = update.installable,
        progress = progress,
        onInstall = { onInstall(update) },
        onDismiss = null
    )
}
