package com.fastshare.app.ui.handtransfer

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.fastshare.app.R
import com.fastshare.app.gesture.GestureState

/**
 * Hand Transfer Mode UI.
 *
 * MediaPipe CameraX pipeline is not yet wired. This screen exposes the product
 * state machine and permission flow honestly until CV integration lands.
 */
@Composable
fun HandTransferScreen() {
    val context = LocalContext.current
    var modeActive by remember { mutableStateOf(false) }
    var hasCamera by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA)
                == PackageManager.PERMISSION_GRANTED
        )
    }
    var gestureState by remember { mutableStateOf(GestureState.IDLE) }

    val cameraLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> hasCamera = granted }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = stringResource(R.string.hand_transfer_mode),
            style = MaterialTheme.typography.titleLarge
        )
        Text(
            text = "All camera frames stay on this device. Hand tracking uses on-device models when enabled.",
            style = MaterialTheme.typography.bodyMedium
        )

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text("Current state", style = MaterialTheme.typography.labelLarge)
                Text(
                    text = if (modeActive) gestureState.name else "MODE_OFF",
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = when {
                        !modeActive -> "Start Hand Transfer Mode to begin."
                        !hasCamera -> "Camera permission required."
                        gestureState == GestureState.IDLE -> "Show your hand to the front camera."
                        else -> "Follow the gesture feedback."
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }

        // Placeholder preview area (CameraX surface will replace this)
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            Text(
                if (modeActive && hasCamera)
                    "Camera preview (MediaPipe pipeline pending)"
                else
                    "Camera idle"
            )
        }

        if (!hasCamera) {
            Button(onClick = { cameraLauncher.launch(Manifest.permission.CAMERA) }) {
                Text("Grant camera permission")
            }
        }

        if (!modeActive) {
            Button(
                onClick = {
                    if (hasCamera) {
                        modeActive = true
                        gestureState = GestureState.IDLE
                    } else {
                        cameraLauncher.launch(Manifest.permission.CAMERA)
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Start Hand Transfer Mode")
            }
        } else {
            OutlinedButton(
                onClick = {
                    modeActive = false
                    gestureState = GestureState.IDLE
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("Stop")
            }
        }

        Text(
            text = "Limitation: full five-finger grab + physical cross-device spatial alignment requires MediaPipe integration and multi-device calibration. Transfer still works via Gallery long-press + Devices.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.outline
        )
    }
}
