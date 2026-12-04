package com.fastshare.app.core

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build

/** Reads the real device facts that [CapabilityProfile] judges. */
object AndroidDeviceFacts {
    const val HAND_MODEL_ASSET = "hand_landmarker.task"

    fun read(context: Context): DeviceFacts {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager?
        val info = ActivityManager.MemoryInfo().also { mi -> am?.getMemoryInfo(mi) }
        val hasFront = context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_FRONT)
        val modelPresent = runCatching {
            context.assets.list("")?.contains(HAND_MODEL_ASSET) == true
        }.getOrDefault(false)
        return DeviceFacts(
            sdkInt = Build.VERSION.SDK_INT,
            supportedAbis = Build.SUPPORTED_ABIS?.toList() ?: emptyList(),
            totalRamBytes = info.totalMem,
            hasFrontCamera = hasFront,
            modelAvailable = modelPresent,
        )
    }
}
