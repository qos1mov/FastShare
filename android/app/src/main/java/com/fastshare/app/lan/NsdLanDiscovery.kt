package com.fastshare.app.lan

import android.annotation.SuppressLint
import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.net.InetAddress
import java.util.concurrent.atomic.AtomicBoolean

/**
 * NSD (mDNS) advertisement and discovery of the LAN part server, while the app is in the foreground.
 *
 * The advertisement carries the service type, this device's id in the service name and the port.
 * Nothing else: no name, no pin, no photo metadata. Discovery keeps only ids that are in
 * [isPaired], so an unpaired FastShare device on the same Wi-Fi is never recorded or dialled, and
 * the pin used for the handshake always comes from the backend device list.
 *
 * Every callback is best effort: NSD fails and flaps on real networks, so failures are reported to
 * [onError] and leave the relay path untouched. Not unit-testable off a device (NsdManager is a
 * framework service); [LanPeers] and [LanService] carry the logic and are covered by JVM tests.
 */
class NsdLanDiscovery(
    context: Context,
    private val peers: LanPeers,
    private val isPaired: (String) -> Boolean,
    private val onError: (Throwable) -> Unit = {}
) {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager
    private val advertising = AtomicBoolean(false)
    private val discovering = AtomicBoolean(false)
    private var registration: NsdManager.RegistrationListener? = null
    private var discovery: NsdManager.DiscoveryListener? = null

    /** Advertises the part server; [deviceId] is this device's own id. */
    fun advertise(deviceId: String, port: Int) {
        if (deviceId.isEmpty() || port <= 0) return
        if (!advertising.compareAndSet(false, true)) return
        val info = NsdServiceInfo().apply {
            serviceName = LanService.nameFor(deviceId)
            serviceType = LanService.TYPE
            setPort(port)
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit

            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) {
                advertising.set(false)
                onError(LanProtocolException("nsd registration failed: $errorCode"))
            }

            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit

            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) =
                onError(LanProtocolException("nsd unregistration failed: $errorCode"))
        }
        registration = listener
        try {
            nsd.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            advertising.set(false)
            registration = null
            onError(e)
        }
    }

    /** Looks for paired peers and records where they are. */
    fun discover() {
        if (!discovering.compareAndSet(false, true)) return
        val listener = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) = Unit

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                discovering.set(false)
                onError(LanProtocolException("nsd discovery failed: $errorCode"))
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) =
                onError(LanProtocolException("nsd stop failed: $errorCode"))

            override fun onDiscoveryStopped(serviceType: String) = Unit

            override fun onServiceFound(info: NsdServiceInfo) {
                val id = LanService.deviceIdOf(info.serviceName ?: return) ?: return
                // Resolve costs a round trip, so it only happens for devices this one is paired with.
                if (!isPaired(id)) return
                resolve(info, id)
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                LanService.deviceIdOf(info.serviceName ?: return)?.let { peers.remove(it) }
            }
        }
        discovery = listener
        try {
            nsd.discoverServices(LanService.TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        } catch (e: Exception) {
            discovering.set(false)
            discovery = null
            onError(e)
        }
    }

    @Suppress("DEPRECATION")
    @SuppressLint("NewApi")
    private fun resolve(info: NsdServiceInfo, deviceId: String) {
        // resolveService is deprecated on API 34+ in favour of a callback-based resolver, but it is
        // still the only API available down to minSdk 26; the behaviour is unchanged.
        try {
            nsd.resolveService(
                info,
                object : NsdManager.ResolveListener {
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) =
                        onError(LanProtocolException("nsd resolve failed: $errorCode"))

                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                        val address: InetAddress? = resolved.host
                        val port = resolved.port
                        if (address == null || port <= 0) return
                        if (!isPaired(deviceId)) return
                        peers.put(deviceId, address, port)
                    }
                }
            )
        } catch (e: Exception) {
            onError(e)
        }
    }

    /** Stops advertising and discovery; safe to call when neither is running. */
    fun stop() {
        if (advertising.compareAndSet(true, false)) {
            registration?.let { runCatching { nsd.unregisterService(it) }.onFailure(onError) }
        }
        registration = null
        if (discovering.compareAndSet(true, false)) {
            discovery?.let { runCatching { nsd.stopServiceDiscovery(it) }.onFailure(onError) }
        }
        discovery = null
        peers.clear()
    }
}
