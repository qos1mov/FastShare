package com.fastshare.app

import android.app.Application
import android.content.Context

class FastShareApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

/** The app-wide container; screens read dependencies from here instead of creating them. */
val Context.appContainer: AppContainer
    get() = (applicationContext as FastShareApp).container
