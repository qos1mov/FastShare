package com.fastshare.app.ui.devices

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.fastshare.app.R
import com.fastshare.app.appContainer
import com.fastshare.app.device.SessionUnavailableException
import com.fastshare.app.network.PairingClaimRequest
import com.fastshare.app.network.PeerDevice
import com.fastshare.app.ui.components.Measure
import com.fastshare.app.ui.components.PrimaryButton
import com.fastshare.app.ui.components.ScreenHeader
import com.fastshare.app.ui.components.ScreenMargin
import com.fastshare.app.ui.components.SecondaryButton
import com.fastshare.app.ui.components.Section
import com.fastshare.app.ui.theme.Timeless
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.launch
import retrofit2.HttpException

private sealed interface DevicesUi {
    data object Loading : DevicesUi
    data class Error(val message: Int) : DevicesUi
    data class Loaded(val devices: List<PeerDevice>) : DevicesUi
}

@Composable
fun DevicesScreen() {
    val container = LocalContext.current.appContainer
    val scope = rememberCoroutineScope()
    var state by remember { mutableStateOf<DevicesUi>(DevicesUi.Loading) }
    var myCode by remember { mutableStateOf<String?>(null) }
    var codeInput by remember { mutableStateOf("") }
    var pairMessage by remember { mutableStateOf<Int?>(null) }

    suspend fun load() {
        state = DevicesUi.Loading
        state = try {
            container.session.withSession { container.api.heartbeat() }
            DevicesUi.Loaded(container.session.withSession { container.api.pairedDevices() })
        } catch (e: CancellationException) {
            throw e
        } catch (e: SessionUnavailableException) {
            DevicesUi.Error(R.string.error_session)
        } catch (e: Exception) {
            DevicesUi.Error(R.string.error_network)
        }
    }

    LaunchedEffect(Unit) { load() }

    Column(Modifier.fillMaxSize()) {
        ScreenHeader(stringResource(R.string.devices)) {
            IconButton(onClick = { scope.launch { load() } }) {
                Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.action_refresh))
            }
        }
        LazyColumn(
            contentPadding = PaddingValues(bottom = 24.dp),
            modifier = Modifier.fillMaxSize().imePadding()
        ) {
            item {
                Measure {
                    Section(stringResource(R.string.devices_pair_title)) {
                        Text(
                            stringResource(R.string.devices_pair_explain),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        SecondaryButton(
                            text = stringResource(R.string.devices_show_code),
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                scope.launch {
                                    try {
                                        myCode = container.session.withSession { container.api.pairingCode() }.code
                                        pairMessage = null
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        pairMessage = R.string.error_network
                                    }
                                }
                            }
                        )
                        myCode?.let {
                            Text(
                                stringResource(R.string.devices_your_code, it),
                                style = MaterialTheme.typography.headlineSmall.copy(fontFamily = FontFamily.Monospace),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(MaterialTheme.colorScheme.surfaceVariant, MaterialTheme.shapes.small)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.small)
                                    .padding(16.dp)
                            )
                        }
                        OutlinedTextField(
                            value = codeInput,
                            onValueChange = { v -> codeInput = v.uppercase().filter { it.isLetterOrDigit() }.take(16) },
                            label = { Text(stringResource(R.string.devices_enter_code)) },
                            singleLine = true,
                            shape = MaterialTheme.shapes.small,
                            textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = FontFamily.Monospace),
                            modifier = Modifier.fillMaxWidth()
                        )
                        PrimaryButton(
                            text = stringResource(R.string.devices_pair_action),
                            enabled = codeInput.length >= 6,
                            modifier = Modifier.fillMaxWidth(),
                            onClick = {
                                scope.launch {
                                    pairMessage = try {
                                        container.session.withSession {
                                            container.api.claimPairing(PairingClaimRequest(codeInput))
                                        }
                                        codeInput = ""
                                        load()
                                        R.string.devices_pair_success
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: HttpException) {
                                        if (e.code() == 400 || e.code() == 404) R.string.devices_pair_invalid else R.string.error_network
                                    } catch (e: Exception) {
                                        R.string.error_network
                                    }
                                }
                            }
                        )
                        pairMessage?.let {
                            Text(
                                stringResource(it),
                                style = MaterialTheme.typography.bodyMedium,
                                color = if (it == R.string.devices_pair_success) Timeless.Success else MaterialTheme.colorScheme.error,
                                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
                            )
                        }
                    }
                }
            }
            when (val s = state) {
                DevicesUi.Loading -> item {
                    Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(strokeWidth = 2.dp)
                    }
                }
                is DevicesUi.Error -> item {
                    Measure {
                        Column(Modifier.fillMaxWidth().padding(ScreenMargin), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(
                                stringResource(s.message),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.error
                            )
                            SecondaryButton(text = stringResource(R.string.action_retry), onClick = { scope.launch { load() } })
                        }
                    }
                }
                is DevicesUi.Loaded -> if (s.devices.isEmpty()) {
                    item {
                        Measure {
                            Text(
                                stringResource(R.string.no_devices),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = ScreenMargin, vertical = 24.dp)
                            )
                        }
                    }
                } else {
                    items(s.devices, key = { it.deviceId }) { device ->
                        Measure {
                            Column {
                                ListItem(
                                    modifier = Modifier.heightIn(min = 72.dp),
                                    headlineContent = { Text(device.name) },
                                    supportingContent = { Text(device.platform) },
                                    trailingContent = {
                                        Text(
                                            stringResource(if (device.online) R.string.device_online else R.string.device_offline),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = if (device.online) Timeless.Success else MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                )
                                HorizontalDivider(color = Timeless.BorderSubtle)
                            }
                        }
                    }
                }
            }
        }
    }
}
