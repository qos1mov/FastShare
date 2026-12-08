package com.fastshare.app.lan

import java.net.InetAddress
import java.util.concurrent.ConcurrentHashMap

/**
 * Where a paired peer was last seen on this network: the address and port its NSD service
 * advertised, plus when it was seen, so a stale entry is never dialled forever.
 */
data class LanPeer(val deviceId: String, val address: InetAddress, val port: Int, val seenAtMs: Long)

/**
 * The peers currently visible on the LAN, keyed by device id.
 *
 * Only paired devices matter, and only the device id is matched: the service advertisement carries
 * the id and nothing else (no name, no photo, no pin), and the pin itself always comes from the
 * backend's device list, never from the network. An entry older than [ttlMs] is treated as gone,
 * so a phone that left the network is not dialled while its connect timeout burns.
 */
class LanPeers(private val nowMs: () -> Long = System::currentTimeMillis, private val ttlMs: Long = DEFAULT_TTL_MS) {
    private val seen = ConcurrentHashMap<String, LanPeer>()

    fun put(deviceId: String, address: InetAddress, port: Int) {
        if (deviceId.isEmpty() || port <= 0) return
        seen[deviceId] = LanPeer(deviceId, address, port, nowMs())
    }

    fun remove(deviceId: String) {
        seen.remove(deviceId)
    }

    fun clear() = seen.clear()

    /** The peer if it was seen recently enough; a stale entry is dropped as it is read. */
    fun get(deviceId: String): LanPeer? {
        val peer = seen[deviceId] ?: return null
        if (nowMs() - peer.seenAtMs >= ttlMs) {
            seen.remove(deviceId, peer)
            return null
        }
        return peer
    }

    fun size(): Int = seen.size

    companion object {
        /** A service seen longer ago than this is assumed gone (NSD loss events can be late). */
        const val DEFAULT_TTL_MS = 60_000L
    }
}

/**
 * Names of the NSD service that carries nothing but a device id.
 *
 * The id is already known to every paired peer (it is in the device list), and an unpaired listener
 * learns only that some FastShare device is on the network, which it can see from the port anyway.
 */
object LanService {
    const val TYPE = "_fastshare._tcp"
    private const val PREFIX = "fastshare-"

    /** Service name for this device; NSD may append a suffix for uniqueness, which [deviceIdOf] ignores. */
    fun nameFor(deviceId: String): String = PREFIX + deviceId

    /**
     * The device id inside a service name, or null when the name is not ours. NSD renames a
     * conflicting service to "name (2)", so a trailing suffix after a space is dropped.
     */
    fun deviceIdOf(serviceName: String): String? {
        if (!serviceName.startsWith(PREFIX)) return null
        val id = serviceName.removePrefix(PREFIX).substringBefore(' ').trim()
        return id.ifEmpty { null }
    }
}
