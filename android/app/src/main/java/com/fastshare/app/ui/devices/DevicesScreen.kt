package com.fastshare.app.ui.devices

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.unit.dp
import com.fastshare.app.R
import com.fastshare.app.appContainer
import com.fastshare.app.device.SessionUnavailableException
import com.fastshare.app.network.PairingClaimRequest
import com.fastshare.app.network.PeerDevice
import kotlinx.coroutines.launch
import retrofit2.HttpException
import kotlin.coroutines.cancellation.CancellationException

private sealed interface DevicesUi {
    data object Loading : DevicesUi
    data class Error(val message: Int) : DevicesUi
    data class Loaded(val devices: List<PeerDevice>) : DevicesUi
}

@OptIn(ExperimentalMaterial3Api::class)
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
        TopAppBar(
            title = { Text(stringResource(R.string.devices)) },
            actions = {
                IconButton(onClick = { scope.launch { load() } }) {
                    Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.action_refresh))
                }
            },
        )
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(stringResource(R.string.devices_pair_title), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.devices_pair_explain), style = MaterialTheme.typography.bodyMedium)
                        OutlinedButton(
                            modifier = Modifier.heightIn(min = 48.dp),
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
                            },
                        ) { Text(stringResource(R.string.devices_show_code)) }
                        myCode?.let {
                            Text(stringResource(R.string.devices_your_code, it), style = MaterialTheme.typography.titleLarge)
                        }
                        OutlinedTextField(
                            value = codeInput,
                            onValueChange = { v -> codeInput = v.uppercase().filter { it.isLetterOrDigit() }.take(16) },
                            label = { Text(stringResource(R.string.devices_enter_code)) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            enabled = codeInput.length >= 6,
                            modifier = Modifier.heightIn(min = 48.dp),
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
                            },
                        ) { Text(stringResource(R.string.devices_pair_action)) }
                        pairMessage?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium) }
                    }
                }
            }
            when (val s = state) {
                DevicesUi.Loading -> item {
                    Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                is DevicesUi.Error -> item {
                    Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(s.message), style = MaterialTheme.typography.bodyMedium)
                        Button(modifier = Modifier.heightIn(min = 48.dp), onClick = { scope.launch { load() } }) {
                            Text(stringResource(R.string.action_retry))
                        }
                    }
                }
                is DevicesUi.Loaded -> if (s.devices.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.no_devices),
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(24.dp),
                        )
                    }
                } else {
                    items(s.devices, key = { it.deviceId }) { device ->
                        ListItem(
                            modifier = Modifier.heightIn(min = 72.dp),
                            headlineContent = { Text(device.name) },
                            supportingContent = { Text(device.platform) },
                            trailingContent = {
                                Text(
                                    stringResource(if (device.online) R.string.device_online else R.string.device_offline),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (device.online) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                                )
                            },
                        )
                    }
                }
            }
        }
    }
}
