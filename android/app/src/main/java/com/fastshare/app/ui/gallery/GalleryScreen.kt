package com.fastshare.app.ui.gallery

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import coil.compose.AsyncImage
import com.fastshare.app.device.DeviceSession
import com.fastshare.app.gallery.GalleryImage
import com.fastshare.app.gallery.GalleryRepository
import com.fastshare.app.network.FastShareApi
import com.fastshare.app.transfer.TransferRepository
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val repo = remember { GalleryRepository(context) }
    val api = remember { FastShareApi.create() }
    val session = remember { DeviceSession(context, api) }
    val transferRepo = remember { TransferRepository(context, api, session) }

    var permissionGranted by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var uploading by remember { mutableStateOf(false) }
    var images by remember { mutableStateOf<List<GalleryImage>>(emptyList()) }
    var error by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf<String?>(null) }

    val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        Manifest.permission.READ_MEDIA_IMAGES
    } else {
        Manifest.permission.READ_EXTERNAL_STORAGE
    }

    val launcher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> permissionGranted = granted }

    LaunchedEffect(Unit) {
        permissionGranted = ContextCompat.checkSelfPermission(
            context, permission
        ) == PackageManager.PERMISSION_GRANTED
    }

    LaunchedEffect(permissionGranted) {
        if (permissionGranted) {
            loading = true
            error = null
            try {
                images = repo.loadImages()
            } catch (e: Exception) {
                error = e.message ?: "Failed to load gallery"
            } finally {
                loading = false
            }
        }
    }

    fun shareImage(image: GalleryImage) {
        scope.launch {
            uploading = true
            status = "Registering…"
            val reg = session.ensureRegistered()
            if (reg.isFailure) {
                status = "Register failed: ${reg.exceptionOrNull()?.message}"
                uploading = false
                return@launch
            }
            val auth = session.authHeader()
            status = "Looking for devices…"
            val online = try {
                auth?.let { api.listOnline(it) } ?: emptyList()
            } catch (e: Exception) {
                emptyList()
            }
            val target = online.firstOrNull()?.deviceId
            status = if (target != null) "Uploading to ${online.first().name}…" else "Uploading (no target)…"
            val result = transferRepo.uploadImage(
                uri = image.uri,
                displayName = image.displayName,
                mimeType = image.mimeType,
                targetDeviceId = target
            )
            uploading = false
            if (result.isSuccess) {
                val t = result.getOrNull()
                status = "Ready: ${t?.transferId?.take(8)}… (${t?.state})"
                Toast.makeText(context, "Transfer created", Toast.LENGTH_SHORT).show()
            } else {
                status = "Upload failed: ${result.exceptionOrNull()?.message}"
            }
        }
    }

    when {
        !permissionGranted -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(
                        "Photo access is needed to show your local gallery.",
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.padding(16.dp)
                    )
                    Button(onClick = { launcher.launch(permission) }) {
                        Text("Grant permission")
                    }
                }
            }
        }
        loading -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
        }
        error != null -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(error ?: "Error")
            }
        }
        images.isEmpty() -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No photos found on this device")
            }
        }
        else -> {
            Column(Modifier.fillMaxSize()) {
                if (status != null || uploading) {
                    Text(
                        text = status ?: "Working…",
                        modifier = Modifier.padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
                Text(
                    "Long-press a photo to upload / offer transfer",
                    modifier = Modifier.padding(horizontal = 12.dp),
                    style = MaterialTheme.typography.labelLarge
                )
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 110.dp),
                    contentPadding = PaddingValues(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(images, key = { it.id }) { image ->
                        AsyncImage(
                            model = image.uri,
                            contentDescription = image.displayName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(1f)
                                .combinedClickable(
                                    onClick = {},
                                    onLongClick = { if (!uploading) shareImage(image) }
                                )
                        )
                    }
                }
            }
        }
    }
}
