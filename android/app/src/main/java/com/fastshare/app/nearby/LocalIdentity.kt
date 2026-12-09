package com.fastshare.app.nearby

import android.content.Context
import android.os.Build
import androidx.core.content.edit
import java.util.UUID

/** This phone's stable id (made once, on the phone) and the name other phones see. No server registers it. */
class LocalIdentity(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("fastshare_identity", Context.MODE_PRIVATE)

    val deviceId: String = prefs.getString(KEY, null) ?: UUID.randomUUID().toString().also { prefs.edit { putString(KEY, it) } }

    val name: String = (Build.MODEL ?: "Android").take(AdvertisedId.MAX_NAME)

    private companion object {
        const val KEY = "device_id"
    }
}
