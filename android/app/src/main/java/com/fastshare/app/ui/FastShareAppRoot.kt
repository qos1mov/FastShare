package com.fastshare.app.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.fastshare.app.R
import com.fastshare.app.ui.gallery.GalleryScreen
import com.fastshare.app.ui.handtransfer.HandTransferScreen
import com.fastshare.app.ui.devices.DevicesScreen
import com.fastshare.app.ui.settings.SettingsScreen
import com.fastshare.app.ui.update.UpdateGateHost

sealed class Screen(val route: String, val titleRes: Int) {
    data object Gallery : Screen("gallery", R.string.gallery)
    data object HandTransfer : Screen("hand_transfer", R.string.hand_transfer_mode)
    data object Devices : Screen("devices", R.string.devices)
    data object Settings : Screen("settings", R.string.settings)
}

@Composable
fun FastShareAppRoot() {
    UpdateGateHost { AppScaffold() }
}

@Composable
private fun AppScaffold() {
    val navController = rememberNavController()
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination

    Scaffold(
        bottomBar = {
            NavigationBar {
                val items = listOf(
                    Screen.Gallery to Icons.Default.GridView,
                    Screen.HandTransfer to Icons.Default.PanTool,
                    Screen.Devices to Icons.Default.Devices,
                    Screen.Settings to Icons.Default.Settings
                )
                items.forEach { (screen, icon) ->
                    NavigationBarItem(
                        icon = { Icon(icon, contentDescription = null) },
                        label = { Text(stringResource(screen.titleRes)) },
                        selected = currentDestination?.hierarchy?.any { it.route == screen.route } == true,
                        onClick = {
                            navController.navigate(screen.route) {
                                popUpTo(navController.graph.startDestinationId) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Screen.Gallery.route,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(Screen.Gallery.route) { GalleryScreen() }
            composable(Screen.HandTransfer.route) { HandTransferScreen() }
            composable(Screen.Devices.route) { DevicesScreen() }
            composable(Screen.Settings.route) { SettingsScreen() }
        }
    }
}
