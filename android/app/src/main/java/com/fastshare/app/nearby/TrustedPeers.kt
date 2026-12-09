package com.fastshare.app.nearby

import android.content.Context
import androidx.core.content.edit

/** A phone the user paired with once. [secret] proves identity on every later connection. */
data class Trusted(val deviceId: String, val name: String, val secret: String)

interface TrustedPeers {
    fun all(): List<Trusted>

    fun get(deviceId: String): Trusted?

    fun put(peer: Trusted)

    fun remove(deviceId: String)
}

class MemoryTrustedPeers : TrustedPeers {
    private val map = linkedMapOf<String, Trusted>()

    @Synchronized override fun all(): List<Trusted> = map.values.toList()

    @Synchronized override fun get(deviceId: String): Trusted? = map[deviceId]

    @Synchronized override fun put(peer: Trusted) {
        map[peer.deviceId] = peer
    }

    @Synchronized override fun remove(deviceId: String) {
        map.remove(deviceId)
    }
}

/** App-private preferences; excluded from backup (see data_extraction_rules). */
class PrefsTrustedPeers(context: Context) : TrustedPeers {
    private val prefs = context.applicationContext.getSharedPreferences("fastshare_trusted_peers", Context.MODE_PRIVATE)

    @Synchronized override fun all(): List<Trusted> = prefs.all.mapNotNull { (id, v) -> decode(id, v as? String) }

    @Synchronized override fun get(deviceId: String): Trusted? = decode(deviceId, prefs.getString(deviceId, null))

    @Synchronized override fun put(peer: Trusted) = prefs.edit { putString(peer.deviceId, "${peer.secret}\n${peer.name}") }

    @Synchronized override fun remove(deviceId: String) = prefs.edit { remove(deviceId) }

    private fun decode(id: String, raw: String?): Trusted? {
        val i = raw?.indexOf('\n') ?: return null
        if (i <= 0) return null
        return Trusted(id, raw.substring(i + 1), raw.substring(0, i))
    }
}
