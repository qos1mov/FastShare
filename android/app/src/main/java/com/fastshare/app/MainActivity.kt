package com.fastshare.app

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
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

    // Offers are signalled over one WebSocket while the app is visible; the receiver
    // re-reads waiting offers on every connect, so nothing sent meanwhile is lost.
    override fun onStart() {
        super.onStart()
        appContainer.preparePreload()
        appContainer.preloadJanitor.start()
        appContainer.offerSocket.start()
        appContainer.startLan()
    }

    override fun onStop() {
        appContainer.preloadJanitor.stop()
        appContainer.offerSocket.stop()
        appContainer.stopLan()
        super.onStop()
    }
}
