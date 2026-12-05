package com.fastshare.app.ui.handtransfer

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.fastshare.app.R
import com.fastshare.app.appContainer
import com.fastshare.app.camera.HandTrackingController
import com.fastshare.app.core.CapabilityProfile
import com.fastshare.app.core.HandModeSupport
import com.fastshare.app.gesture.GestureState
import com.fastshare.app.gesture.GestureStateMachine
import com.fastshare.app.gesture.HandObservationMapper
import com.fastshare.app.gesture.HitTester
import com.fastshare.app.ui.components.ContentMaxWidth
import com.fastshare.app.ui.components.Measure
import com.fastshare.app.ui.components.PrimaryButton
import com.fastshare.app.ui.components.ScreenHeader
import com.fastshare.app.ui.components.ScreenMargin
import com.fastshare.app.ui.components.SecondaryButton
import com.fastshare.app.ui.settings.labelRes
import com.fastshare.app.ui.theme.Timeless
import com.google.mediapipe.tasks.core.Delegate

/** Receiver zone: the screen edge toward the paired phone (right side until calibration lands). */
private const val RECEIVER_ZONE_ID = "receiver-edge"
private const val RECEIVER_EDGE_X = 0.8f
private const val PHOTO_ZONE_Y = 0.4f

/**
 * Hand Transfer Mode.
 *
 * The camera runs only while the mode is on and the app is in the foreground. Frames are
 * analysed on this phone and never uploaded or recorded. Not verified on a physical phone yet.
 */
@Composable
fun HandTransferScreen(selectedPhotoId: String? = null, capability: CapabilityProfile = LocalContext.current.appContainer.capability) {
    if (!capability.handModeAvailable) {
        HandModeUnavailable(capability)
        return
    }
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var hasCamera by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        )
    }
    var modeActive by rememberSaveable { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf(false) }
    var gestureState by remember { mutableStateOf(GestureState.IDLE) }

    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasCamera = granted
        if (granted) modeActive = true
    }

    val machine = remember { GestureStateMachine() }
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val main = remember { ContextCompat.getMainExecutor(context) }
    val controller = remember(selectedPhotoId) {
        val mapper = HandObservationMapper(
            photoHit = HitTester { _, y -> if (selectedPhotoId != null && y > PHOTO_ZONE_Y) selectedPhotoId else null },
            receiverHit = HitTester { x, _ -> if (x > RECEIVER_EDGE_X) RECEIVER_ZONE_ID else null }
        )
        HandTrackingController(
            context = context,
            lifecycleOwner = owner,
            mapper = mapper,
            onObservation = { obs ->
                val s = machine.onObservation(obs)
                main.execute { gestureState = s }
            },
            onError = {
                main.execute {
                    cameraError = true
                    modeActive = false
                }
            },
            delegate = if (capability.useCpuDelegate) Delegate.CPU else Delegate.GPU
        )
    }

    // Leaving the foreground turns the mode off, so the camera never resumes on its own.
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) modeActive = false }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    DisposableEffect(modeActive, hasCamera, controller) {
        if (modeActive && hasCamera) {
            machine.reset()
            gestureState = GestureState.IDLE
            cameraError = false
            controller.start(previewView)
        }
        onDispose { controller.stop() }
    }

    val running = modeActive && hasCamera
    Column(modifier = Modifier.fillMaxSize()) {
        ScreenHeader(stringResource(R.string.hand_transfer_mode)) {
            if (running) {
                val label = stringResource(R.string.hand_camera_on)
                Box(
                    Modifier.size(8.dp).clip(CircleShape).background(Timeless.Error)
                        .semantics { contentDescription = label }
                )
                Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(end = 8.dp))
            }
        }

        Box(
            modifier = Modifier.fillMaxWidth().weight(1f).background(Timeless.Secondary),
            contentAlignment = Alignment.Center
        ) {
            if (running) {
                AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
            } else {
                Text(
                    text = stringResource(R.string.hand_privacy),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.widthIn(max = ContentMaxWidth).verticalScroll(rememberScrollState()).padding(24.dp)
                )
            }
        }

        HandStatusCard(
            running = running,
            cameraError = cameraError,
            selectedPhotoId = selectedPhotoId,
            gestureState = gestureState,
            capability = capability,
            hasCamera = hasCamera,
            modeActive = modeActive,
            onGrantCamera = { cameraLauncher.launch(Manifest.permission.CAMERA) },
            onStart = { modeActive = true },
            onStop = { modeActive = false }
        )
    }
}

/** Status and the one camera action of Hand Mode; stateless so it can be tested without a camera. */
@Composable
fun HandStatusCard(
    running: Boolean,
    cameraError: Boolean,
    selectedPhotoId: String?,
    gestureState: GestureState,
    capability: CapabilityProfile,
    hasCamera: Boolean,
    modeActive: Boolean,
    onGrantCamera: () -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    Measure(modifier) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(modifier = Modifier.fillMaxWidth().padding(ScreenMargin), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = statusText(running, cameraError, selectedPhotoId, gestureState),
                    style = MaterialTheme.typography.titleMedium,
                    color = if (cameraError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
                if (capability.support == HandModeSupport.DEGRADED) {
                    Text(
                        text = stringResource(capability.labelRes()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Timeless.Warning
                    )
                }
                when {
                    !hasCamera -> PrimaryButton(
                        text = stringResource(R.string.hand_grant_camera),
                        onClick = onGrantCamera,
                        modifier = Modifier.fillMaxWidth()
                    )
                    !modeActive -> PrimaryButton(
                        text = stringResource(if (cameraError) R.string.action_retry else R.string.hand_start),
                        onClick = onStart,
                        modifier = Modifier.fillMaxWidth()
                    )
                    else -> SecondaryButton(
                        text = stringResource(R.string.hand_stop),
                        onClick = onStop,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}

@Composable
private fun statusText(running: Boolean, cameraError: Boolean, photo: String?, state: GestureState): String = when {
    cameraError -> stringResource(R.string.hand_camera_error)
    !running -> stringResource(R.string.hand_state_off)
    photo == null && state == GestureState.IDLE -> stringResource(R.string.hand_no_photo)
    else -> stringResource(
        when (state) {
            GestureState.IDLE -> R.string.hand_state_idle
            GestureState.HAND_DETECTED -> R.string.hand_state_hand
            GestureState.APPROACHING_PHOTO -> R.string.hand_state_approaching
            GestureState.GRAB_CONFIRMING -> R.string.hand_state_grab
            GestureState.HOLDING -> R.string.hand_state_holding
            GestureState.NEAR_RECEIVER -> R.string.hand_state_near
            GestureState.RELEASE_CONFIRMING -> R.string.hand_state_release
            GestureState.RELEASED -> R.string.hand_state_released
            GestureState.CANCELLED -> R.string.hand_state_cancelled
            GestureState.TRACKING_LOST -> R.string.hand_state_lost
        }
    )
}

/** Shown instead of the camera when this phone cannot run Hand Mode; the reason is stated. */
@Composable
fun HandModeUnavailable(capability: CapabilityProfile, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxSize()) {
        ScreenHeader(stringResource(R.string.hand_transfer_mode))
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Measure {
                Column(Modifier.padding(horizontal = ScreenMargin, vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(
                        text = stringResource(capability.labelRes()),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    Text(
                        stringResource(R.string.hand_unsupported_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
