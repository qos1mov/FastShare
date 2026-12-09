package com.fastshare.app.ui.gallery

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import coil.request.ImageRequest
import com.fastshare.app.R
import com.fastshare.app.appContainer
import com.fastshare.app.camera.CameraAccess
import com.fastshare.app.camera.CameraAccessPolicy
import com.fastshare.app.device.SessionUnavailableException
import com.fastshare.app.drop.DropStatusKind
import com.fastshare.app.effects.BackdropBlurPool
import com.fastshare.app.gallery.GalleryImage
import com.fastshare.app.gallery.GalleryRepository
import com.fastshare.app.network.PeerDevice
import com.fastshare.app.transfer.FileTooLargeException
import com.fastshare.app.transfer.IncomingEvent
import com.fastshare.app.transfer.SendResult
import com.fastshare.app.transfer.TransferErrors
import com.fastshare.app.ui.components.ContentMaxWidth
import com.fastshare.app.ui.components.PrimaryButton
import com.fastshare.app.ui.components.QuietButton
import com.fastshare.app.ui.components.ScreenHeader
import com.fastshare.app.ui.components.ScreenMargin
import com.fastshare.app.ui.components.SecondaryButton
import com.fastshare.app.ui.messageRes
import com.fastshare.app.ui.theme.Timeless
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch

enum class PhotoAccess { FULL, PARTIAL, DENIED }

private fun photoAccess(context: Context): PhotoAccess {
    fun granted(p: String) = ContextCompat.checkSelfPermission(context, p) == PackageManager.PERMISSION_GRANTED
    return when {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && granted(Manifest.permission.READ_MEDIA_IMAGES) -> PhotoAccess.FULL
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            granted(Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED) -> PhotoAccess.PARTIAL
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU && granted(Manifest.permission.READ_EXTERNAL_STORAGE) -> PhotoAccess.FULL
        else -> PhotoAccess.DENIED
    }
}

private fun requestedPermissions(): Array<String> = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE -> arrayOf(
        Manifest.permission.READ_MEDIA_IMAGES,
        Manifest.permission.READ_MEDIA_VISUAL_USER_SELECTED
    )
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen() {
    val context = LocalContext.current
    val container = context.appContainer
    val scope = rememberCoroutineScope()
    var access by remember { mutableStateOf(photoAccess(context)) }
    var images by remember { mutableStateOf<List<GalleryImage>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var endReached by remember { mutableStateOf(false) }
    var loadFailed by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<GalleryImage?>(null) }
    val pickedStore = LocalContext.current.appContainer.pickedPhoto
    val pickedImage by pickedStore.collectAsState()
    val pickedId = pickedImage?.id?.toString()
    var receivers by remember { mutableStateOf<List<PeerDevice>?>(null) }
    var status by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    var shownReceipt by remember { mutableIntStateOf(0) }
    val hand = rememberHandShare(picked = pickedImage, enabled = access != PhotoAccess.DENIED)
    val incomingEvent by container.incoming.events.collectAsState()
    var cameraBlocked by rememberSaveable { mutableStateOf(false) }
    val cameraLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val rationale = context.findActivityOrNull()?.let {
            ActivityCompat.shouldShowRequestPermissionRationale(it, Manifest.permission.CAMERA)
        } ?: false
        cameraBlocked = CameraAccessPolicy.resolve(granted, askedBefore = true, showRationale = rationale) == CameraAccess.BLOCKED
    }

    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        access = photoAccess(context)
    }

    suspend fun loadMore(reset: Boolean) {
        if (loading) return
        loading = true
        loadFailed = false
        try {
            val offset = if (reset) 0 else images.size
            val page = container.gallery.loadPage(offset)
            images = if (reset) page else images + page
            endReached = page.size < GalleryRepository.PAGE_SIZE
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadFailed = true
        } finally {
            loading = false
        }
    }

    LaunchedEffect(access) {
        if (access != PhotoAccess.DENIED) loadMore(reset = true)
    }

    val gridState = rememberLazyGridState()
    val nearEnd by remember {
        derivedStateOf {
            val last = gridState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            last >= images.size - 12
        }
    }
    LaunchedEffect(nearEnd, images.size) {
        if (nearEnd && !endReached && images.isNotEmpty()) loadMore(reset = false)
    }

    fun send(image: GalleryImage, target: PeerDevice) {
        selected = null
        scope.launch {
            sending = true
            status = context.getString(R.string.gallery_sending, target.name)
            status = try {
                when (container.transfers.send(image.uri, target.deviceId, image.displayName, image.mimeType)) {
                    is SendResult.Sent -> context.getString(R.string.gallery_sent, target.name)
                    SendResult.AlreadyInFlight -> context.getString(R.string.gallery_already_sending)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: FileTooLargeException) {
                context.getString(R.string.gallery_too_large)
            } catch (e: SessionUnavailableException) {
                context.getString(R.string.error_session)
            } catch (e: Exception) {
                context.getString(TransferErrors.classify(e).messageRes())
            } finally {
                sending = false
            }
        }
    }

    fun chooseReceiver(image: GalleryImage) {
        selected = image
        receivers = null
        scope.launch {
            receivers = try {
                container.session.withSession { container.api.pairedDevices() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                status = context.getString(R.string.error_network)
                emptyList()
            }
        }
    }

    selected?.let { image ->
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(stringResource(R.string.gallery_send_without_gesture)) },
            shape = MaterialTheme.shapes.large,
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            tonalElevation = 0.dp,
            modifier = Modifier.border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.large),
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.gallery_choose_receiver), style = MaterialTheme.typography.titleMedium)
                    val list = receivers
                    when {
                        list == null -> CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                        list.isEmpty() -> Text(stringResource(R.string.gallery_no_receiver))
                        else -> list.forEach { device ->
                            SecondaryButton(
                                text = device.name,
                                modifier = Modifier.fillMaxWidth(),
                                onClick = { send(image, device) }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                QuietButton(text = stringResource(R.string.action_cancel), onClick = { selected = null })
            }
        )
    }

    val receipt = hand.receivedUri
    if (receipt != null && hand.receivedToken != shownReceipt) {
        AlertDialog(
            onDismissRequest = { shownReceipt = hand.receivedToken },
            title = { Text(stringResource(R.string.hand_drop_received)) },
            shape = MaterialTheme.shapes.large,
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            tonalElevation = 0.dp,
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AsyncImage(
                        model = ImageRequest.Builder(context).data(receipt).size(RECEIPT_PX).build(),
                        contentDescription = stringResource(R.string.hand_landing_photo),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().height(RECEIPT_HEIGHT)
                    )
                    Text(stringResource(R.string.hand_drop_saved), style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                PrimaryButton(text = stringResource(R.string.action_ok), onClick = { shownReceipt = hand.receivedToken })
            }
        )
    }

    LaunchedEffect(incomingEvent) {
        if (incomingEvent is IncomingEvent.Saved && access != PhotoAccess.DENIED) loadMore(reset = true)
    }

    when (val event = incomingEvent) {
        is IncomingEvent.Saved -> AlertDialog(
            onDismissRequest = { container.incoming.dismiss() },
            title = { Text(stringResource(R.string.hand_drop_received)) },
            shape = MaterialTheme.shapes.large,
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            tonalElevation = 0.dp,
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AsyncImage(
                        model = ImageRequest.Builder(context).data(event.uri).size(RECEIPT_PX).build(),
                        contentDescription = stringResource(R.string.hand_landing_photo),
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.fillMaxWidth().height(RECEIPT_HEIGHT)
                    )
                    Text(stringResource(R.string.hand_drop_saved), style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                PrimaryButton(text = stringResource(R.string.action_ok), onClick = { container.incoming.dismiss() })
            }
        )
        is IncomingEvent.Failed -> AlertDialog(
            onDismissRequest = { container.incoming.dismiss() },
            title = { Text(stringResource(R.string.hand_drop_failed)) },
            shape = MaterialTheme.shapes.large,
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            tonalElevation = 0.dp,
            text = { Text(stringResource(TransferErrors.classify(event.error).messageRes())) },
            confirmButton = {
                PrimaryButton(text = stringResource(R.string.action_ok), onClick = { container.incoming.dismiss() })
            }
        )
        else -> Unit
    }

    val sendLabel = stringResource(R.string.gallery_send_without_gesture)
    val selectLabel = stringResource(R.string.gallery_select_photo)

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(stringResource(R.string.gallery))
        when {
            access == PhotoAccess.DENIED -> GalleryPermissionDenied(onGrant = { launcher.launch(requestedPermissions()) })
            images.isEmpty() && loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(strokeWidth = 2.dp)
            }
            images.isEmpty() && loadFailed -> CenteredMessage(
                title = stringResource(R.string.gallery_error),
                body = null,
                action = stringResource(R.string.action_retry),
                onAction = { scope.launch { loadMore(reset = true) } }
            )
            images.isEmpty() -> GalleryEmpty(
                partial = access == PhotoAccess.PARTIAL,
                onSelectMore = { launcher.launch(requestedPermissions()) }
            )
            else -> Column(Modifier.fillMaxSize()) {
                if (access == PhotoAccess.PARTIAL) {
                    QuietButton(
                        text = stringResource(R.string.gallery_partial_access) + " " + stringResource(R.string.action_select_more_photos),
                        modifier = Modifier.padding(horizontal = 4.dp),
                        onClick = { launcher.launch(requestedPermissions()) }
                    )
                }
                Text(
                    status ?: handHint(hand) ?: stringResource(R.string.gallery_tap_hint),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .padding(horizontal = ScreenMargin, vertical = 12.dp)
                        .semantics { liveRegion = LiveRegionMode.Polite }
                )
                if (sending) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = Timeless.Info)
                }
                val density = LocalDensity.current.density
                val blurPool = remember(hand.effectsProfile.enableBlur, hand.effectsProfile.blurRadiusDp, density) {
                    if (hand.effectsProfile.enableBlur && hand.effectsProfile.blurRadiusDp > 0f) {
                        BackdropBlurPool(hand.effectsProfile.blurRadiusDp * density)
                    } else {
                        null
                    }
                }
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    LazyVerticalGrid(
                        state = gridState,
                        columns = GridCells.Adaptive(minSize = 112.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val progress = hand.backdropProgress?.floatValue ?: 0f
                                renderEffect = if (blurPool != null && progress > 0f) {
                                    blurPool.forFraction(progress)
                                } else {
                                    null
                                }
                            }
                    ) {
                        items(images, key = { it.id }) { image ->
                            val isPicked = pickedId == image.id.toString()
                            AsyncImage(
                                model = ImageRequest.Builder(context).data(image.uri).size(THUMBNAIL_PX).build(),
                                contentDescription = stringResource(R.string.photo_content_description, image.displayName),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(1f)
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .then(if (isPicked) Modifier.border(3.dp, MaterialTheme.colorScheme.primary) else Modifier)
                                    .alpha(if (isPicked) 0.75f else 1f)
                                    .semantics { this.selected = isPicked }
                                    .combinedClickable(
                                        onClickLabel = selectLabel,
                                        onClick = { pickedStore.value = toggleSingle(pickedImage, image) },
                                        onLongClickLabel = sendLabel,
                                        onLongClick = { if (!sending) chooseReceiver(image) }
                                    )
                            )
                        }
                    }
                    HandFlightOverlay(hand, pickedImage, Modifier.fillMaxSize())
                    HandArrivalOverlay(hand, Modifier.fillMaxSize())
                }
                val picked = pickedImage
                GalleryHandFooter(
                    notice = HandNotices.resolve(container.capability.handModeAvailable, hand.hasCamera, cameraBlocked, hand.cameraFailure),
                    capability = container.capability,
                    failure = hand.cameraFailure,
                    hasPicked = picked != null,
                    sending = sending,
                    onGrant = { cameraLauncher.launch(Manifest.permission.CAMERA) },
                    onOpenSettings = { context.openAppSettings() },
                    onRetry = hand.retryCamera,
                    onSend = { picked?.let { chooseReceiver(it) } }
                )
            }
        }
    }
}

private const val THUMBNAIL_PX = 256

/** Photo access was refused; the only action asks again. */
@Composable
fun GalleryPermissionDenied(onGrant: () -> Unit) {
    CenteredMessage(
        title = stringResource(R.string.gallery_permission_title),
        body = stringResource(R.string.media_permission_rationale),
        action = stringResource(R.string.action_grant_permission),
        onAction = onGrant
    )
}

/** No photos to show; with partial access the user can select more. */
@Composable
fun GalleryEmpty(partial: Boolean, onSelectMore: () -> Unit) {
    CenteredMessage(
        title = stringResource(R.string.gallery_empty),
        body = null,
        action = if (partial) stringResource(R.string.action_select_more_photos) else null,
        onAction = onSelectMore
    )
}

/** Left-aligned message block; scrolls so large font sizes never hide the action. */
@Composable
private fun CenteredMessage(title: String, body: String?, action: String?, onAction: () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .widthIn(max = ContentMaxWidth)
                .fillMaxWidth()
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
            body?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            action?.let { PrimaryButton(text = it, modifier = Modifier.fillMaxWidth(), onClick = onAction) }
        }
    }
}

private const val RECEIPT_PX = 1024
private val RECEIPT_HEIGHT = 220.dp

/** One line of hand-sharing status, or null when the gallery should show its own hint. */
@Composable
private fun handHint(hand: HandShareState): String? {
    // A failed camera is explained by HandCameraNotice with its retry action.
    if (hand.cameraFailure != null) return null
    return when (hand.dropStatus) {
        DropStatusKind.UPLOADING -> stringResource(R.string.hand_drop_uploading)
        DropStatusKind.WINDOW_OPEN -> stringResource(R.string.hand_drop_window)
        DropStatusKind.CANCELLED -> stringResource(R.string.hand_state_cancelled)
        DropStatusKind.FAILED -> stringResource(hand.dropFailure?.messageRes() ?: R.string.hand_drop_failed)
        DropStatusKind.RECEIVED -> stringResource(R.string.hand_drop_received)
        DropStatusKind.NOTHING_TO_RECEIVE -> stringResource(R.string.hand_drop_nothing)
        DropStatusKind.SAVED -> stringResource(R.string.hand_drop_saved)
        DropStatusKind.NO_RECEIVER -> stringResource(R.string.hand_no_receiver)
        DropStatusKind.NONE -> when {
            !hand.running -> null
            hand.carrying -> stringResource(R.string.hand_state_holding)
            hand.isSender -> stringResource(R.string.gallery_hand_ready)
            else -> stringResource(R.string.hand_receive_hint)
        }
    }
}
