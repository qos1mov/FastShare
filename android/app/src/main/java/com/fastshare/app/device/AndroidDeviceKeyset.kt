package com.fastshare.app.device

import android.content.Context
import com.fastshare.app.preload.KeyWrap
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.integration.android.AndroidKeysetManager

/** Stores the HPKE keyset in private preferences, encrypted by an Android Keystore master key. */
object AndroidDeviceKeyset {
    private const val KEYSET_NAME = "fastshare_hpke_keyset"
    private const val PREF_FILE = "fastshare_device_keys"
    private const val MASTER_KEY_URI = "android-keystore://fastshare_hpke_master"

    fun loadOrCreate(context: Context): KeysetHandle = AndroidKeysetManager.Builder()
        .withSharedPref(context.applicationContext, KEYSET_NAME, PREF_FILE)
        .withKeyTemplate(KeyWrap.keyTemplate())
        .withMasterKeyUri(MASTER_KEY_URI)
        .build()
        .keysetHandle
}
