package com.fastshare.app.ui.gallery

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.fastshare.app.appContainer
import com.fastshare.app.camera.CameraFailure
import com.fastshare.app.camera.CameraFailures
import com.fastshare.app.camera.HandTrackingController
import com.fastshare.app.core.CapabilityProfile
import com.fastshare.app.drop.DropStatusKind
import com.fastshare.app.drop.HandDropSession
import com.fastshare.app.drop.RealDropPort
import com.fastshare.app.drop.ReceiverChoice
import com.fastshare.app.effects.FeelMoment
import com.fastshare.app.effects.GlassSupport
import com.fastshare.app.effects.HeldPhotoShape
import com.fastshare.app.effects.LandingOverlay
import com.fastshare.app.effects.WhoopChoreographer
import com.fastshare.app.effects.WhoopOverlay
import com.fastshare.app.effects.performFeel
import com.fastshare.app.effects.performHaptic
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
import com.fastshare.app.preload.ApiPreloadHook
import com.fastshare.app.preload.ApiPreloadSenderPort
import com.fastshare.app.preload.PreloadSender
import com.fastshare.app.preload.PreviewEncoder
import com.fastshare.app.transfer.TransferErrors
import com.fastshare.app.transfer.TransferFailure
import com.google.mediapipe.tasks.core.Delegate
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay

/** The whole grid is the grab area, so the picked photo starts where the user sees it. */
private const val DEFAULT_PHOTO_X = 0.5f
private const val DEFAULT_PHOTO_Y = 0.5f
private const val STALL_POLL_MS = 200L
private const val CAMERA_ASPECT = 3f / 4f

/** What the hand layer wants the gallery to show; the screen owns every pixel. */
data class HandShareState(
    val running: Boolean = false,
    val hasCamera: Boolean = false,
    val gestureState: GestureState = GestureState.IDLE,
    val dropStatus: DropStatusKind = DropStatusKind.NONE,
    val dropFailure: TransferFailure? = null,
    val cameraFailure: CameraFailure? = null,
    val receivedUri: String? = null,
    val receivedToken: Int = 0,
    val receiverName: String? = null,
    val isSender: Boolean = false,
    val whoop: WhoopChoreographer? = null,
    val retryCamera: () -> Unit = {}
) {
    /** True while the photo rides the hand, so the gallery can draw it travelling. */
    val carrying: Boolean get() = isSender && gestureState.carriesPhoto
}

/**
 * Hand sharing inside the gallery: the front camera reads the hand with no preview on screen, so
 * the photo grid stays visible while a closed hand grabs the picked photo and an open hand near the
 * other phone releases it. A phone with no picked photo is the receiver; it claims a released photo,
 * verifies the SHA-256, saves it and reports the saved uri. Camera frames never leave the phone.
 * Not verified on a physical phone yet.
 */
@Composable
fun rememberHandShare(
    picked: GalleryImage?,
    enabled: Boolean,
    capability: CapabilityProfile = LocalContext.current.appContainer.capability
): HandShareState {
    val context = LocalContext.current
    val container = context.appContainer
    val owner = LocalLifecycleOwner.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val available = enabled && capability.handModeAvailable

    var hasCamera by remember { mutableStateOf(cameraGranted(context)) }
    var gestureState by remember { mutableStateOf(GestureState.IDLE) }
    var dropStatus by remember { mutableStateOf(DropStatusKind.NONE) }
    var dropFailure by remember { mutableStateOf<TransferFailure?>(null) }
    var cameraFailure by remember { mutableStateOf<CameraFailure?>(null) }
    var lastHeld by remember { mutableStateOf<String?>(null) }
    var receivedUri by remember { mutableStateOf<String?>(null) }
    var receivedToken by remember { mutableIntStateOf(0) }
    var peers by remember { mutableStateOf<List<PeerDevice>>(emptyList()) }
    var foreground by remember { mutableStateOf(true) }

    // One photo at a time: with a picked photo this phone sends, without one it receives,
    // and while a paired phone carries a photo here this phone receives even with a pick.
    val carryDeadline by container.incomingCarry.deadline.collectAsState()
    var carryNow by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(carryDeadline) {
        carryNow = SystemClock.elapsedRealtime()
        while (carryNow < carryDeadline) {
            delay(CARRY_TICK_MS)
            carryNow = SystemClock.elapsedRealtime()
        }
    }
    val isSender = HandShareRole.isSender(picked != null, carryNow < carryDeadline)
    val receiveFlag = remember { AtomicBoolean(false) }
    SideEffect { receiveFlag.set(!isSender) }

    val machine = remember { GestureStateMachine() }
    val rearm = remember { TerminalRearm() }
    val watchdog = remember { StallWatchdog() }
    val whoop = remember { WhoopChoreographer(reducedMotion = reducedMotion(context)) }
    val main = remember { ContextCompat.getMainExecutor(context) }
    val photoHit = remember { RectHitTester() }
    val viewport = remember { Viewport(CAMERA_ASPECT, CAMERA_ASPECT) }

    // The picked photo fills the grab area, so a closed hand anywhere over the grid takes it.
    val pickedId = picked?.id?.toString()
    LaunchedEffect(pickedId) {
        photoHit.update(pickedId?.let { listOf(it to NormRect(0f, 0f, 1f, 1f)) } ?: emptyList())
    }

    val port = remember {
        RealDropPort(container.api, container.session, container.transfers) { id ->
            picked?.takeIf { it.id.toString() == id }
        }
    }
    val session = remember {
        HandDropSession(
            scope = scope,
            port = port,
            takeClaim = port::takeClaim,
            save = { container.transfers.receiveReleased(it) },
            onStatus = { dropStatus = it },
            onFailure = {
                dropFailure = TransferErrors.classify(it)
                whoop.onSendFailed(SystemClock.uptimeMillis())
                performFeel(view, FeelMoment.ERROR)
            },
            onPreloadFallback = { android.util.Log.w("FastShare", "preload skipped, held transfer used", it) },
            onHaptic = { performHaptic(view, it) },
            onSaved = { uri ->
                receivedUri = uri
                receivedToken += 1
            }
        )
    }

    val receiverId = ReceiverChoice.resolve(peers, null)
    SideEffect {
        session.receiverId = receiverId
        session.receiverPreload = container.receiverPreload
    }

    val currentPicked = rememberUpdatedState(picked)
    val currentPeers = rememberUpdatedState(peers)
    val preloadHook = remember {
        ApiPreloadHook(
            sender = PreloadSender(ApiPreloadSenderPort(container.api, container.session, container.lanServed)),
            photo = { id ->
                currentPicked.value?.takeIf { it.id.toString() == id }?.let { PreviewEncoder.photoOf(context.contentResolver, it) }
            },
            peers = { currentPeers.value },
            discardCall = { id ->
                container.preloadCache.discard(id)
                container.session.withSession { container.api.discardPreload(id) }
            }
        )
    }
    SideEffect { session.preloadHook = preloadHook }

    LaunchedEffect(available) {
        if (!available) return@LaunchedEffect
        peers = try {
            container.session.withSession { container.api.pairedDevices() }
                .also { list -> container.lanPath.updatePins(list.associate { it.deviceId to it.tlsPin }) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            emptyList()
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
                    // The camera thread and the UI reset share the machine; one lock orders them.
                    val (s, held) = synchronized(machine) {
                        if (rearm.shouldReset(machine.state, obs)) machine.reset()
                        watchdog.onObservation(obs.timestampMs, SystemClock.uptimeMillis())
                        machine.onObservation(obs) to machine.heldPhotoId()
                    }
                    main.execute {
                        if (obs.isHandPresent) {
                            // The predicted pose leads the camera by its measured latency (<= 50 ms).
                            val pose = obs.pose
                            if (pose == null) {
                                whoop.onHand(obs.handCenterX, obs.handCenterY)
                            } else {
                                whoop.onHand(pose.x, pose.y)
                                whoop.onPose(pose.logPalmSize, pose.rotationDeg, pose.tiltXDeg, pose.tiltYDeg)
                            }
                        }
                        if (held != null) lastHeld = held
                        whoop.onState(s, SystemClock.uptimeMillis(), DEFAULT_PHOTO_X, DEFAULT_PHOTO_Y)
                        session.onSenderState(s, held)
                        gestureState = s
                    }
                }
            },
            onError = { main.execute { cameraFailure = CameraFailures.classify(it) } },
            delegate = if (capability.useCpuDelegate) Delegate.CPU else Delegate.GPU
        )
    }

    // Leaving the foreground stops the camera; it never resumes on its own.
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            foreground = HandShareLifecycle.foregroundAfter(event, foreground)
            if (event == Lifecycle.Event.ON_RESUME) hasCamera = cameraGranted(context)
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val running = HandShareLifecycle.running(available, hasCamera, foreground, cameraFailure)

    // Switching between sending and receiving restarts the camera on a quiet machine.
    DisposableEffect(running, isSender, controller) {
        if (running) {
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
            controller.start(null)
        }
        onDispose {
            controller.stop()
            if (HandShareLifecycle.cancelHeldOnStop(running, isSender)) session.cancelHeld()
        }
    }

    // A camera that stops delivering frames still times a held photo out.
    LaunchedEffect(running, isSender) {
        if (!running || !isSender) return@LaunchedEffect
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

    return HandShareState(
        running = running,
        hasCamera = hasCamera,
        retryCamera = { cameraFailure = null },
        gestureState = gestureState,
        dropStatus = dropStatus,
        dropFailure = dropFailure,
        cameraFailure = cameraFailure,
        receivedUri = receivedUri,
        receivedToken = receivedToken,
        receiverName = peers.firstOrNull { it.deviceId == receiverId }?.name,
        isSender = isSender,
        whoop = whoop
    )
}

/**
 * Draws the photo arriving on the receiver: it streaks in and lands with one hop. Keyed on
 * [HandShareState.receivedToken] so every save plays it once.
 */
@Composable
fun HandArrivalOverlay(state: HandShareState, modifier: Modifier = Modifier) {
    val arrivalView = LocalView.current
    val token = state.receivedToken
    if (token == 0 || state.isSender) return
    val context = LocalContext.current
    LandingOverlay(
        token = token,
        reducedMotion = reducedMotion(context),
        modifier = modifier.fillMaxSize(),
        tier = GlassSupport.tierFor(Build.VERSION.SDK_INT, context.appContainer.capability.useCpuDelegate),
        onImpact = { performFeel(arrivalView, FeelMoment.LAND) }
    ) {
        HandPhotoThumb(state.receivedUri?.toUri())
    }
}

/** Draws the picked photo riding the hand; nothing is drawn unless this phone is sending. */
@Composable
fun HandFlightOverlay(state: HandShareState, photo: GalleryImage?, modifier: Modifier = Modifier) {
    val choreographer = state.whoop
    if (!state.running || !state.isSender || choreographer == null) return
    val context = LocalContext.current
    val tier = GlassSupport.tierFor(Build.VERSION.SDK_INT, context.appContainer.capability.useCpuDelegate)
    WhoopOverlay(choreographer, running = true, modifier = modifier.fillMaxSize(), tier = tier) {
        HandPhotoThumb(photo?.uri)
    }
}

private fun cameraGranted(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

private fun reducedMotion(context: Context): Boolean = android.provider.Settings.Global.getFloat(
    context.contentResolver,
    android.provider.Settings.Global.ANIMATOR_DURATION_SCALE,
    1f
) == 0f

/** The photo drawn riding the hand; decorative, because the status text is the accessible signal. */
@Composable
private fun HandPhotoThumb(data: Any?, modifier: Modifier = Modifier) {
    val shape = HeldPhotoShape
    val context = LocalContext.current
    val density = LocalDensity.current.density
    val config = LocalConfiguration.current
    val thumbPx = remember(density, config.screenWidthDp, config.screenHeightDp) {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? android.app.ActivityManager
        val widthPx = (config.screenWidthDp * density).toInt()
        val heightPx = (config.screenHeightDp * density).toInt()
        HandThumbSize.px(density, widthPx, heightPx, lowRam = am?.isLowRamDevice == true)
    }
    if (data == null) {
        Box(modifier.fillMaxSize().clip(shape).background(MaterialTheme.colorScheme.primaryContainer))
    } else {
        AsyncImage(
            model = ImageRequest.Builder(LocalContext.current).data(data).size(thumbPx).build(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier.fillMaxSize().clip(shape)
        )
    }
}

private const val CARRY_TICK_MS = 250L
