package com.fastshare.app.lan

import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap

/**
 * Receiver side of the direct Wi-Fi path: decides whether a preload part can be asked for over the LAN.
 *
 * A part is dialled only when all of this holds: this device's own pin is published ([enabled]), the
 * preload's source is known from its offer frame, the source is a paired device with a valid pin in
 * the backend device list, and NSD has seen that device on this network. The pin used for the
 * handshake always comes from the backend list, never from the network. Anything missing returns
 * null, which [RacingPartSource] treats as a LAN miss, so the relay is used without the user noticing.
 */
class LanPath(
    private val peers: LanPeers,
    private val dial: (peer: LanPeer, pin: String, preloadId: String, part: LanPartProtocol.Part) -> InputStream?
) {
    private val pins = ConcurrentHashMap<String, String>()
    private val sources = ConcurrentHashMap<String, String>()

    /** True once the server holds this device's pin; before that no peer could verify us. */
    @Volatile
    var enabled: Boolean = false

    /** Replaces the paired-device pins (device id to tls_pin); devices without a valid pin are left out. */
    fun updatePins(devices: Map<String, String?>) {
        val fresh = devices.mapNotNull { (id, pin) -> pin?.takeIf { LanPin.isValid(it) }?.let { id to it } }.toMap()
        pins.keys.retainAll(fresh.keys)
        pins.putAll(fresh)
    }

    fun isPaired(deviceId: String): Boolean = pins.containsKey(deviceId)

    /** Pins a client certificate must match to be served; read at every handshake. */
    fun trustedPins(): Set<String> = pins.values.toSet()

    fun onOffer(preloadId: String, sourceDeviceId: String) {
        sources[preloadId] = sourceDeviceId
    }

    fun onDiscard(preloadId: String) {
        sources.remove(preloadId)
    }

    /** Opens the part from its source over the LAN, or null when the LAN path cannot serve it. */
    fun fetch(preloadId: String, part: LanPartProtocol.Part): InputStream? {
        if (!enabled) return null
        val source = sources[preloadId] ?: return null
        val pin = pins[source] ?: return null
        val peer = peers.get(source) ?: return null
        return dial(peer, pin, preloadId, part)
    }
}
