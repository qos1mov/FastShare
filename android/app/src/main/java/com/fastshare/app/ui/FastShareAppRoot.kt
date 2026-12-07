package com.fastshare.app.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.fastshare.app.R
import com.fastshare.app.ui.devices.DevicesScreen
import com.fastshare.app.ui.gallery.GalleryScreen
import com.fastshare.app.ui.update.UpdateGateHost

sealed class Screen(val route: String, val titleRes: Int) {
    data object Gallery : Screen("gallery", R.string.gallery)
    data object Devices : Screen("devices", R.string.devices)
}

private const val TRANSITION_MS = 120

/** Room kept free at the bottom of each screen so the floating switch never covers a control. */
internal val NavToggleClearance = 88.dp

/** The screen the floating switch opens: Gallery and Devices swap; anything else opens Devices. */
fun toggleTarget(currentRoute: String?): Screen = if (currentRoute == Screen.Devices.route) Screen.Gallery else Screen.Devices

@Composable
fun FastShareAppRoot() {
    UpdateGateHost { AppShell() }
}

/** No bottom bar and no Settings: the app opens on Gallery and one round button switches screens. */
@Composable
private fun AppShell() {
    val navController = rememberNavController()
    val entry by navController.currentBackStackEntryAsState()
    val target = toggleTarget(entry?.destination?.route)

    Scaffold(
        floatingActionButton = {
            NavToggleButton(
                target = target,
                onClick = {
                    if (target == Screen.Gallery) {
                        // Gallery is the start destination, so going back keeps system back consistent.
                        if (!navController.popBackStack(Screen.Gallery.route, inclusive = false)) {
                            navController.navigate(Screen.Gallery.route)
                        }
                    } else {
                        navController.navigate(Screen.Devices.route) { launchSingleTop = true }
                    }
                }
            )
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Screen.Gallery.route,
            modifier = Modifier
                .padding(innerPadding)
                .consumeWindowInsets(innerPadding)
                .padding(bottom = NavToggleClearance),
            // A short cross-fade; Compose scales it with the system animator duration setting.
            enterTransition = { fadeIn(tween(TRANSITION_MS)) },
            exitTransition = { fadeOut(tween(TRANSITION_MS)) }
        ) {
            composable(Screen.Gallery.route) { GalleryScreen() }
            composable(Screen.Devices.route) { DevicesScreen() }
        }
    }
}

/** Round floating switch; it shows the icon and name of the screen it opens. */
@Composable
fun NavToggleButton(target: Screen, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val icon = if (target == Screen.Devices) Icons.Default.Devices else Icons.Default.GridView
    FloatingActionButton(
        onClick = onClick,
        modifier = modifier,
        shape = CircleShape,
        containerColor = MaterialTheme.colorScheme.primary,
        contentColor = MaterialTheme.colorScheme.onPrimary
    ) {
        Icon(icon, contentDescription = stringResource(target.titleRes))
    }
}
