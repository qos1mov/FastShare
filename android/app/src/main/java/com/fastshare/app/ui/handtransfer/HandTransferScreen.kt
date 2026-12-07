package com.fastshare.app.ui.handtransfer

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.fastshare.app.R
import com.fastshare.app.appContainer
import com.fastshare.app.camera.CameraAccess
import com.fastshare.app.camera.CameraAccessPolicy
import com.fastshare.app.camera.CameraFailure
import com.fastshare.app.camera.CameraFailures
import com.fastshare.app.camera.HandTrackingController
import com.fastshare.app.core.CapabilityProfile
import com.fastshare.app.core.HandModeSupport
import com.fastshare.app.drop.DropStatusKind
import com.fastshare.app.drop.HandDropSession
import com.fastshare.app.drop.RealDropPort
import com.fastshare.app.drop.ReceiverChoice
import com.fastshare.app.effects.LandingOverlay
import com.fastshare.app.effects.WhoopChoreographer
import com.fastshare.app.effects.WhoopOverlay
import com.fastshare.app.effects.performHaptic
import com.fastshare.app.effects.performLandingThud
import com.fastshare.app.gallery.GalleryImage
import com.fastshare.app.gesture.GestureState
import com.fastshare.app.gesture.GestureStateMachine
import com.fastshare.app.gesture.HandObservationMapper
import com.fastshare.app.gesture.NormRect
import com.fastshare.app.gesture.ReceiverSide
import com.fastshare.app.gesture.ReceiverZone
import com.fastshare.app.gesture.RectHitTester
import com.fastshare.app.gesture.StallWatchdog
import com.fastshare.app.gesture.TerminalRearm
import com.fastshare.app.gesture.Viewport
import com.fastshare.app.gesture.ZoneHitTester
import com.fastshare.app.network.PeerDevice
import com.fastshare.app.transfer.TransferErrors
import com.fastshare.app.transfer.TransferFailure
import com.fastshare.app.ui.components.ContentMaxWidth
import com.fastshare.app.ui.components.Measure
import com.fastshare.app.ui.components.PrimaryButton
import com.fastshare.app.ui.components.ScreenHeader
import com.fastshare.app.ui.components.ScreenMargin
import com.fastshare.app.ui.components.SecondaryButton
import com.fastshare.app.ui.gallery.withPickedFirst
import com.fastshare.app.ui.messageRes
import com.fastshare.app.ui.settings.labelRes
import com.fastshare.app.ui.theme.Timeless
import com.google.mediapipe.tasks.core.Delegate
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlin.math.max
import kotlinx.coroutines.delay

private const val SHELF_COUNT = 12
private const val THUMBNAIL_PX = 256
private const val DEFAULT_PHOTO_X = 0.5f
private const val DEFAULT_PHOTO_Y = 0.85f

/** How often a stalled camera is checked for (the hold timeout itself is 800 ms). */
private const val STALL_POLL_MS = 200L

/** The front camera delivers 4:3 frames; upright in portrait that is 3:4 (width / height). */
private const val CAMERA_ASPECT = 3f / 4f

/** Where the camera box sits in the window; the shelf rectangles are normalised against it. */
private class BoxGeometry {
    var x = 0f
    var y = 0f
    var w = 1f
    var h = 1f
}

/**
 * Hand Transfer Mode.
 *
 * Sender: the photo shelf lists real photos; grabbing one with a closed hand over its on-screen
 * rectangle, swinging to the receiver edge and opening the hand opens a correlation window on the
 * server (the sender never completes a transfer). Receiver: a closed-then-open hand claims the held
 * photo, which is verified by SHA-256, saved and shown with the landing effect.
 * Camera frames are analysed on this phone and never uploaded or recorded.
 * Not verified on a physical phone yet.
 */
@Composable
fun HandTransferScreen(selectedPhotoId: String? = null, capability: CapabilityProfile = LocalContext.current.appContainer.capability) {
    if (!capability.handModeAvailable) {
        HandModeUnavailable(capability)
        return
    }
    val context = LocalContext.current
    val container = context.appContainer
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    var hasCamera by remember { mutableStateOf(cameraGranted(context)) }
    var cameraAsked by rememberSaveable { mutableStateOf(false) }
    var cameraBlocked by rememberSaveable { mutableStateOf(false) }
    var modeActive by rememberSaveable { mutableStateOf(false) }
    var receiveMode by rememberSaveable { mutableStateOf(false) }
    var cameraError by remember { mutableStateOf(false) }
    var cameraFailure by remember { mutableStateOf<CameraFailure?>(null) }
    var gestureState by remember { mutableStateOf(GestureState.IDLE) }
    var shelf by remember { mutableStateOf<List<GalleryImage>>(emptyList()) }
    var dropStatus by remember { mutableStateOf(DropStatusKind.NONE) }
    var dropFailure by remember { mutableStateOf<TransferFailure?>(null) }
    var lastHeld by remember { mutableStateOf<String?>(null) }
    var landingUri by remember { mutableStateOf<String?>(null) }
    var landingToken by remember { mutableIntStateOf(0) }
    var peers by remember { mutableStateOf<List<PeerDevice>>(emptyList()) }
    var chosenReceiver by rememberSaveable { mutableStateOf<String?>(null) }

    val receiveFlag = remember { AtomicBoolean(false) }
    SideEffect { receiveFlag.set(receiveMode) }

    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        cameraAsked = true
        hasCamera = granted
        val rationale = context.findActivity()?.let {
            ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CAMERA)
        } ?: false
        cameraBlocked = CameraAccessPolicy.resolve(granted, cameraAsked, rationale) == CameraAccess.BLOCKED
        if (granted) modeActive = true
    }

    val machine = remember { GestureStateMachine() }
    val rearm = remember { TerminalRearm() }
    val watchdog = remember { StallWatchdog() }
    val reduced = remember { systemReducedMotion(context) }
    val whoop = remember(reduced) { WhoopChoreographer(reducedMotion = reduced) }
    val previewView = remember { PreviewView(context).apply { scaleType = PreviewView.ScaleType.FILL_CENTER } }
    val main = remember { ContextCompat.getMainExecutor(context) }
    val geo = remember { BoxGeometry() }
    val rects = remember { HashMap<String, NormRect>() }
    val photoHit = remember { RectHitTester() }
    val viewport = remember { Viewport(CAMERA_ASPECT, CAMERA_ASPECT) }

    fun publishRects() {
        photoHit.update(shelf.mapNotNull { img -> rects[img.id.toString()]?.let { img.id.toString() to it } })
    }

    val port = remember {
        RealDropPort(container.api, container.session, container.transfers) { id -> shelf.firstOrNull { it.id.toString() == id } }
    }
    val session = remember {
        HandDropSession(
            scope = scope,
            port = port,
            takeClaim = port::takeClaim,
            save = { container.transfers.receiveReleased(it) },
            onStatus = { dropStatus = it },
            onFailure = { dropFailure = TransferErrors.classify(it) },
            onHaptic = { performHaptic(view, it) },
            onSaved = { uri ->
                landingUri = uri
                landingToken += 1
            }
        )
    }

    // The user picks the receiving phone; the app never guesses between paired phones (audit B-1).
    val receiverId = ReceiverChoice.resolve(peers, chosenReceiver)
    SideEffect { session.receiverId = receiverId }

    LaunchedEffect(Unit) {
        try {
            shelf = withPickedFirst(container.pickedPhoto.value, container.gallery.loadPage(0, SHELF_COUNT), SHELF_COUNT)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            shelf = emptyList()
        }
        try {
            peers = container.session.withSession { container.api.pairedDevices() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            peers = emptyList()
        }
    }

    val controller = remember {
        val mapper = HandObservationMapper(
            photoHit = photoHit,
            receiverHit = ZoneHitTester(ReceiverZone.ID, ReceiverZone.rect(ReceiverSide.RIGHT)),
            viewport = viewport
        )
        HandTrackingController(
            context = context,
            lifecycleOwner = owner,
            mapper = mapper,
            onObservation = { obs ->
                if (receiveFlag.get()) {
                    main.execute { session.onReceiverObservation(obs) }
                } else {
                    // A finished gesture re-arms on the camera thread, so the next one works (audit B-8).
                    // The camera thread and the UI reset share the machine; one lock orders them (audit B-2).
                    val (s, held) = synchronized(machine) {
                        if (rearm.shouldReset(machine.state, obs)) machine.reset()
                        watchdog.onObservation(obs.timestampMs, SystemClock.uptimeMillis())
                        machine.onObservation(obs) to machine.heldPhotoId()
                    }
                    main.execute {
                        if (obs.isHandPresent) whoop.onHand(obs.handCenterX, obs.handCenterY)
                        if (held != null) lastHeld = held
                        val home = rects[held ?: lastHeld]
                        whoop.onState(s, SystemClock.uptimeMillis(), home?.centerX ?: DEFAULT_PHOTO_X, home?.centerY ?: DEFAULT_PHOTO_Y)
                        session.onSenderState(s, held)
                        gestureState = s
                    }
                }
            },
            onError = {
                main.execute {
                    cameraError = true
                    cameraFailure = CameraFailures.classify(it)
                    modeActive = false
                }
            },
            delegate = if (capability.useCpuDelegate) Delegate.CPU else Delegate.GPU
        )
    }

    // Leaving the foreground turns the mode off, so the camera never resumes on its own.
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_STOP -> modeActive = false
                // Settings may have granted or revoked the camera while the app was away.
                Lifecycle.Event.ON_RESUME -> {
                    hasCamera = cameraGranted(context)
                    if (hasCamera) cameraBlocked = false
                }
                else -> Unit
            }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    // Switching sender/receiver restarts the camera so the gesture machine is reset on a quiet thread.
    DisposableEffect(modeActive, hasCamera, controller, receiveMode) {
        val active = modeActive && hasCamera
        if (active) {
            synchronized(machine) {
                machine.reset()
                rearm.clear()
                watchdog.reset()
            }
            whoop.reset()
            session.reset()
            gestureState = GestureState.IDLE
            dropStatus = DropStatusKind.NONE
            dropFailure = null
            lastHeld = null
            cameraError = false
            cameraFailure = null
            controller.start(previewView)
        }
        onDispose {
            controller.stop()
            if (active && !receiveMode) session.cancelHeld()
        }
    }

    val running = modeActive && hasCamera

    // A camera that stops delivering frames still times a held photo out (GestureEvent.Tick).
    LaunchedEffect(running, receiveMode) {
        if (!running || receiveMode) return@LaunchedEffect
        while (true) {
            delay(STALL_POLL_MS)
            val now = SystemClock.uptimeMillis()
            val ticked = synchronized(machine) {
                val ts = watchdog.tickTimestamp(now) ?: return@synchronized null
                machine.onTick(ts) to machine.heldPhotoId()
            } ?: continue
            session.onSenderState(ticked.first, ticked.second)
            gestureState = ticked.first
        }
    }
    val heldImage = shelf.firstOrNull { it.id.toString() == lastHeld }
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
        Row(
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp)
                .toggleable(value = receiveMode, role = Role.Switch, onValueChange = { receiveMode = it }),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.hand_receive_mode), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Switch(checked = receiveMode, onCheckedChange = null)
        }
        if (!receiveMode && peers.isNotEmpty()) {
            ReceiverPicker(peers, receiverId) { chosenReceiver = it }
        }

        Box(
            modifier = Modifier.fillMaxWidth().weight(1f).background(Timeless.Secondary)
                .onGloballyPositioned { c ->
                    val p = c.positionInRoot()
                    geo.x = p.x
                    geo.y = p.y
                    geo.w = max(1f, c.size.width.toFloat())
                    geo.h = max(1f, c.size.height.toFloat())
                    viewport.viewAspect = geo.w / geo.h
                },
            contentAlignment = Alignment.Center
        ) {
            if (running) {
                AndroidView(factory = { previewView }, modifier = Modifier.fillMaxSize())
                if (receiveMode) {
                    LandingOverlay(
                        token = landingToken,
                        reducedMotion = reduced,
                        modifier = Modifier.fillMaxSize(),
                        onImpact = { performLandingThud(view) }
                    ) { PhotoThumb(landingUri, description = stringResource(R.string.hand_landing_photo)) }
                } else {
                    PhotoShelf(
                        images = shelf,
                        modifier = Modifier.align(Alignment.BottomCenter),
                        onRect = { id, b ->
                            rects[id] = NormRect(
                                (b.left - geo.x) / geo.w,
                                (b.top - geo.y) / geo.h,
                                (b.right - geo.x) / geo.w,
                                (b.bottom - geo.y) / geo.h
                            )
                            publishRects()
                        },
                        onGone = { id ->
                            rects.remove(id)
                            publishRects()
                        }
                    )
                    WhoopOverlay(whoop, running = true, modifier = Modifier.fillMaxSize()) { PhotoThumb(heldImage?.uri) }
                }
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
            selectedPhotoId = if (receiveMode) "receive" else shelf.firstOrNull()?.id?.toString() ?: selectedPhotoId,
            gestureState = gestureState,
            capability = capability,
            hasCamera = hasCamera,
            modeActive = modeActive,
            onGrantCamera = { cameraLauncher.launch(Manifest.permission.CAMERA) },
            cameraBlocked = cameraBlocked,
            onOpenSettings = { context.openAppSettings() },
            cameraFailure = cameraFailure,
            onStart = { modeActive = true },
            onStop = { modeActive = false },
            extraStatus = dropStatusText(dropStatus, receiveMode, running, hasPeers = peers.isNotEmpty(), failure = dropFailure)
        )
    }
}

/** One row of real photos over the camera preview; each thumbnail reports its on-screen bounds. */
@Composable
private fun PhotoShelf(
    images: List<GalleryImage>,
    onRect: (String, Rect) -> Unit,
    onGone: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    Column(
        modifier = modifier.fillMaxWidth().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f)).padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(stringResource(R.string.hand_shelf_title), style = MaterialTheme.typography.labelMedium, color = Color.White)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(images, key = { it.id }) { image ->
                val id = image.id.toString()
                DisposableEffect(id) { onDispose { onGone(id) } }
                AsyncImage(
                    model = ImageRequest.Builder(context).data(image.uri).size(THUMBNAIL_PX).build(),
                    contentDescription = stringResource(R.string.photo_content_description, image.displayName),
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(72.dp).clip(RoundedCornerShape(8.dp))
                        .onGloballyPositioned { c -> onRect(id, c.boundsInRoot()) }
                )
            }
        }
    }
}

/** The paired phones; a held photo goes only to the one picked here (audit B-1). */
@Composable
private fun ReceiverPicker(peers: List<PeerDevice>, selectedId: String?, onPick: (String) -> Unit) {
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).selectableGroup()) {
        Text(stringResource(R.string.hand_receiver_title), style = MaterialTheme.typography.labelLarge)
        peers.forEach { peer ->
            val selected = peer.deviceId == selectedId
            Row(
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
                    .selectable(selected = selected, role = Role.RadioButton, onClick = { onPick(peer.deviceId) }),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = selected, onClick = null)
                Spacer(Modifier.width(8.dp))
                Text(peer.name, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                Text(
                    stringResource(if (peer.online) R.string.device_online else R.string.device_offline),
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

/**
 * The photo drawn by the effects. The held photo is decorative (the status text is the accessible
 * signal); the received photo is named so a screen reader can find it (audit B-10).
 */
@Composable
private fun PhotoThumb(data: Any?, modifier: Modifier = Modifier, description: String? = null) {
    val shape = RoundedCornerShape(12.dp)
    if (data == null) {
        Box(modifier.fillMaxSize().clip(shape).background(MaterialTheme.colorScheme.primaryContainer))
    } else {
        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current).data(data).size(THUMBNAIL_PX).build(),
            contentDescription = description,
            contentScale = ContentScale.Crop,
            modifier = modifier.fillMaxSize().clip(shape)
        )
    }
}

@Composable
private fun dropStatusText(
    kind: DropStatusKind,
    receiveMode: Boolean,
    running: Boolean,
    hasPeers: Boolean,
    failure: TransferFailure? = null
): String? = when (kind) {
    DropStatusKind.UPLOADING -> stringResource(R.string.hand_drop_uploading)
    DropStatusKind.WINDOW_OPEN -> stringResource(R.string.hand_drop_window)
    DropStatusKind.CANCELLED -> stringResource(R.string.hand_state_cancelled)
    DropStatusKind.FAILED -> stringResource(failure?.messageRes() ?: R.string.hand_drop_failed)
    DropStatusKind.RECEIVED -> stringResource(R.string.hand_drop_received)
    DropStatusKind.NOTHING_TO_RECEIVE -> stringResource(R.string.hand_drop_nothing)
    DropStatusKind.SAVED -> stringResource(R.string.hand_drop_saved)
    DropStatusKind.NO_RECEIVER -> stringResource(if (hasPeers) R.string.hand_choose_receiver else R.string.hand_no_receiver)
    DropStatusKind.NONE -> if (receiveMode && running) stringResource(R.string.hand_receive_hint) else null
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
    modifier: Modifier = Modifier,
    extraStatus: String? = null,
    cameraBlocked: Boolean = false,
    onOpenSettings: () -> Unit = {},
    cameraFailure: CameraFailure? = null
) {
    Measure(modifier) {
        Column {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Column(modifier = Modifier.fillMaxWidth().padding(ScreenMargin), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = if (cameraError && cameraFailure != null) {
                        stringResource(cameraFailure.messageRes())
                    } else {
                        statusText(running, cameraError, selectedPhotoId, gestureState)
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = if (cameraError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                )
                extraStatus?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                    )
                }
                if (capability.support == HandModeSupport.DEGRADED) {
                    Text(
                        text = stringResource(capability.labelRes()),
                        style = MaterialTheme.typography.bodyMedium,
                        color = Timeless.Warning
                    )
                }
                if (!hasCamera && cameraBlocked) {
                    Text(
                        text = stringResource(R.string.hand_camera_blocked),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                when {
                    !hasCamera && cameraBlocked -> PrimaryButton(
                        text = stringResource(R.string.hand_open_settings),
                        onClick = onOpenSettings,
                        modifier = Modifier.fillMaxWidth()
                    )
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

private fun systemReducedMotion(context: Context): Boolean =
    Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

private fun cameraGranted(context: android.content.Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private tailrec fun android.content.Context.findActivity(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}

private fun android.content.Context.openAppSettings() {
    val intent = android.content.Intent(
        android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
        android.net.Uri.fromParts("package", packageName, null)
    ).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
    startActivity(intent)
}

private fun CameraFailure.messageRes(): Int = when (this) {
    CameraFailure.IN_USE -> R.string.hand_camera_in_use
    CameraFailure.DISABLED -> R.string.hand_camera_disabled
    CameraFailure.NO_CAMERA -> R.string.hand_camera_missing
    CameraFailure.MODEL -> R.string.hand_camera_model
    CameraFailure.OTHER -> R.string.hand_camera_error
}
