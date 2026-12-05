package com.fastshare.app.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.fastshare.app.R
import com.fastshare.app.ui.devices.DevicesScreen
import com.fastshare.app.ui.gallery.GalleryScreen
import com.fastshare.app.ui.handtransfer.HandTransferScreen
import com.fastshare.app.ui.settings.SettingsScreen
import com.fastshare.app.ui.update.UpdateGateHost

sealed class Screen(val route: String, val titleRes: Int) {
    data object Gallery : Screen("gallery", R.string.gallery)
    data object HandTransfer : Screen("hand_transfer", R.string.nav_hand_mode)
    data object Devices : Screen("devices", R.string.devices)
    data object Settings : Screen("settings", R.string.settings)
}

private const val TRANSITION_MS = 120
private const val NAV_MAX_FONT_SCALE = 1.3f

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
            Column {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                NavigationBar(containerColor = MaterialTheme.colorScheme.background, tonalElevation = 0.dp) {
                    val items = listOf(
                        Screen.Gallery to Icons.Default.GridView,
                        Screen.HandTransfer to Icons.Default.PanTool,
                        Screen.Devices to Icons.Default.Devices,
                        Screen.Settings to Icons.Default.Settings
                    )
                    items.forEach { (screen, icon) ->
                        NavigationBarItem(
                            icon = { Icon(icon, contentDescription = null) },
                            label = { NavLabel(stringResource(screen.titleRes)) },
                            colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = MaterialTheme.colorScheme.onSurface,
                                selectedTextColor = MaterialTheme.colorScheme.onSurface,
                                indicatorColor = MaterialTheme.colorScheme.secondaryContainer,
                                unselectedIconColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                unselectedTextColor = MaterialTheme.colorScheme.onSurfaceVariant
                            ),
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
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Screen.Gallery.route,
            modifier = Modifier.padding(innerPadding).consumeWindowInsets(innerPadding),
            // A short cross-fade; Compose scales it with the system animator duration setting.
            enterTransition = { fadeIn(tween(TRANSITION_MS)) },
            exitTransition = { fadeOut(tween(TRANSITION_MS)) }
        ) {
            composable(Screen.Gallery.route) { GalleryScreen() }
            composable(Screen.HandTransfer.route) { HandTransferScreen() }
            composable(Screen.Devices.route) { DevicesScreen() }
            composable(Screen.Settings.route) { SettingsScreen() }
        }
    }
}

/**
 * Bottom bar label. The bar has a fixed height and four equal slots, so label scaling stops at
 * [NAV_MAX_FONT_SCALE] to keep words whole; screen content still follows the full system setting.
 */
@Composable
private fun NavLabel(text: String) {
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, density.fontScale.coerceAtMost(NAV_MAX_FONT_SCALE))) {
        Text(text, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
