package com.fastshare.app.ui.devices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.fastshare.app.R
import com.fastshare.app.appContainer
import com.fastshare.app.ui.components.PrimaryButton
import com.fastshare.app.ui.components.QuietButton
import com.fastshare.app.ui.components.ScreenHeader
import com.fastshare.app.ui.components.ScreenMargin
import com.fastshare.app.ui.components.SecondaryButton
import com.fastshare.app.ui.components.Section

/**
 * Pairing and paired phones, with no server: phones in range are listed; tapping one makes both screens
 * show the same 4 digits and the user confirms they match. After that the pair reconnects on its own.
 */
@Composable
fun DevicesScreen() {
    val container = LocalContext.current.appContainer
    val paired by container.nearby.peers.collectAsState()
    val nearby by container.nearby.nearby.collectAsState()
    val request by container.nearby.pairRequest.collectAsState()

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(stringResource(R.string.devices))
        LazyColumn(contentPadding = PaddingValues(bottom = 24.dp), modifier = Modifier.fillMaxSize()) {
            item {
                Section(stringResource(R.string.devices_pair_title)) {
                    Text(
                        stringResource(R.string.devices_pair_explain),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            item {
                Section(stringResource(R.string.devices_nearby_title)) {
                    if (nearby.isEmpty()) {
                        Text(
                            stringResource(R.string.devices_nearby_none),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    nearby.forEach { device ->
                        PrimaryButton(
                            text = "${stringResource(R.string.devices_pair_action)}: ${device.name}",
                            modifier = Modifier.fillMaxWidth(),
                            onClick = { container.nearby.pair(device.deviceId) }
                        )
                    }
                }
            }
            item {
                Section(stringResource(R.string.devices)) {
                    if (paired.isEmpty()) {
                        Text(
                            stringResource(R.string.no_devices),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            items(paired, key = { it.deviceId }) { device ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = ScreenMargin, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(device.name, style = MaterialTheme.typography.titleMedium)
                        Text(
                            stringResource(if (device.online) R.string.device_online else R.string.device_offline),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    SecondaryButton(
                        text = stringResource(R.string.devices_forget),
                        onClick = { container.nearby.forget(device.deviceId) }
                    )
                }
            }
        }
    }

    request?.let { r ->
        AlertDialog(
            onDismissRequest = { container.nearby.confirmPair(false) },
            title = { Text(stringResource(R.string.devices_confirm_title)) },
            shape = MaterialTheme.shapes.large,
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            text = { Text(stringResource(R.string.devices_confirm_body, r.name, r.digits), style = MaterialTheme.typography.bodyLarge) },
            confirmButton = {
                PrimaryButton(text = stringResource(R.string.devices_confirm_yes), onClick = { container.nearby.confirmPair(true) })
            },
            dismissButton = {
                QuietButton(text = stringResource(R.string.action_cancel), onClick = { container.nearby.confirmPair(false) })
            }
        )
    }
}
