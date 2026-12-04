package com.fastshare.app.ui.update

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import com.fastshare.app.appContainer
import com.fastshare.app.update.UpdateStatus
import kotlinx.coroutines.launch

/** What the app does with the result of the startup update check. */
sealed interface UpdateGate {
    /** False only for a required update: there is no way past it. */
    val dismissible: Boolean

    /** Mandatory, or the installed build is below the server minimum. */
    data class Blocking(val update: UpdateStatus.Available) : UpdateGate {
        override val dismissible: Boolean get() = false
    }

    data class Optional(val update: UpdateStatus.Available) : UpdateGate {
        override val dismissible: Boolean get() = true
    }

    /** Up to date, not checked yet, or the server was unreachable: the app opens normally. */
    data object None : UpdateGate {
        override val dismissible: Boolean get() = true
    }
}

/** Pure mapping; a failed check never blocks the app (fail open, block only on REQUIRED). */
fun gateFor(status: UpdateStatus): UpdateGate = when (status) {
    is UpdateStatus.Available -> if (status.required) UpdateGate.Blocking(status) else UpdateGate.Optional(status)
    UpdateStatus.UpToDate, UpdateStatus.Unknown, is UpdateStatus.Unreachable -> UpdateGate.None
}

/** The dismiss action UpdateScreen receives: always null for a blocking gate. */
fun dismissActionFor(gate: UpdateGate, dismiss: () -> Unit): (() -> Unit)? = if (gate.dismissible) dismiss else null

/**
 * Runs the update check once at startup. A required update replaces the whole app with
 * [UpdateScreen] (no dismiss control, back is consumed); an optional one can be put off.
 */
@Composable
fun UpdateGateHost(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val container = remember(context) { context.appContainer }
    val scope = rememberCoroutineScope()
    var gate by remember { mutableStateOf<UpdateGate>(UpdateGate.None) }
    var dismissed by rememberSaveable { mutableStateOf(false) }
    var progress by remember { mutableStateOf<UpdateProgress>(UpdateProgress.Idle) }

    LaunchedEffect(Unit) { gate = gateFor(container.updateChecker().check()) }

    UpdateGateContent(
        gate = gate,
        dismissed = dismissed,
        progress = progress,
        onInstall = { update ->
            scope.launch {
                progress = UpdateProgress.Downloading(null)
                progress = container.updates.downloadVerifyInstall(update.manifest) { fraction ->
                    progress = if (fraction == null) UpdateProgress.Verifying else UpdateProgress.Downloading(fraction)
                }
            }
        },
        onDismiss = { dismissed = true },
        content = content,
    )
}

/**
 * Renders the gate. A blocking gate shows [UpdateScreen] with no dismiss action and consumes
 * back, so the app behind it cannot be reached.
 */
@Composable
fun UpdateGateContent(
    gate: UpdateGate,
    dismissed: Boolean,
    progress: UpdateProgress,
    onInstall: (UpdateStatus.Available) -> Unit,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    val update = when (gate) {
        is UpdateGate.Blocking -> gate.update
        is UpdateGate.Optional -> if (dismissed) null else gate.update
        UpdateGate.None -> null
    }
    if (update == null) {
        content()
        return
    }
    if (!gate.dismissible) {
        // A required update has no way back into the app; back is consumed here.
        BackHandler(enabled = true) {}
    }
    UpdateScreen(
        manifest = update.manifest,
        required = !gate.dismissible,
        installable = update.installable,
        progress = progress,
        onInstall = { onInstall(update) },
        onDismiss = dismissActionFor(gate, onDismiss),
    )
}
