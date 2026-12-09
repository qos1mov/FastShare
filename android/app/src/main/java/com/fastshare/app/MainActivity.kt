package com.fastshare.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.fastshare.app.nearby.NearbyPermissions
import com.fastshare.app.ui.BrandSplash
import com.fastshare.app.ui.FastShareAppRoot
import com.fastshare.app.ui.theme.FastShareTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        // The app is always dark, so system bar icons stay light whatever the system theme is.
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT)
        )
        setContent {
            FastShareTheme {
                var splashVisible by rememberSaveable { mutableStateOf(true) }
                Box(modifier = Modifier.fillMaxSize()) {
                    Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        FastShareAppRoot()
                    }
                    if (splashVisible) BrandSplash(onFinished = { splashVisible = false })
                }
            }
        }
    }

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        appContainer.startNearby()
    }

    // Phones look for each other only while the app is visible: no background radio, no server.
    override fun onStart() {
        super.onStart()
        val missing = NearbyPermissions.missing(this)
        if (missing.isEmpty()) appContainer.startNearby() else permissions.launch(missing.toTypedArray())
    }

    override fun onStop() {
        appContainer.stopNearby()
        super.onStop()
    }
}
