package com.fastshare.app.lan

import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext

/**
 * This device's LAN TLS identity: one self-signed certificate whose SHA-256 is the pin peers see in
 * the device list. The private key never leaves the device and is never published.
 *
 * Both roles use mTLS, so the same identity serves and dials. [sslContext] builds a context that
 * presents this certificate and trusts only what [trust] accepts (a published pin).
 */
class LanIdentity(val privateKey: PrivateKey, val certificate: X509Certificate) {
    /** The value published with PUT /api/v1/devices/me/tls-pin. */
    val pin: String by lazy { LanPin.of(certificate) }

    fun sslContext(trust: PinnedTrustManager): SSLContext {
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry(ALIAS, privateKey, EMPTY_PASSWORD, arrayOf(certificate))
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(store, EMPTY_PASSWORD)
        return SSLContext.getInstance(PROTOCOL).apply { init(kmf.keyManagers, arrayOf(trust), SecureRandom()) }
    }

    companion object {
        const val ALIAS = "fastshare_lan"
        const val PROTOCOL = "TLSv1.2"

        /** In-memory PKCS12 only; the key material itself lives in the Android Keystore. */
        private val EMPTY_PASSWORD = CharArray(0)
    }
}

/**
 * Publishes this device's pin once per process. The server keeps the first pin for a device
 * (409 for a different one), so a device that regenerated its certificate cannot take the LAN path
 * any more: [LanPublication.Refused] records that and the caller stays on the relay.
 */
class LanPublisher(private val identity: () -> LanIdentity, private val publish: suspend (String) -> Unit) {
    sealed interface LanPublication {
        /** The pin on the server equals this device's pin: the LAN path may be used. */
        data class Published(val pin: String) : LanPublication

        /** A different pin is already pinned for this device; the LAN path stays off. */
        data class Refused(val error: Throwable) : LanPublication

        /** Offline or a server error: nothing is known yet, try again on the next start. */
        data class Unknown(val error: Throwable) : LanPublication
    }

    suspend fun publishPin(): LanPublication {
        val pin = try {
            identity().pin
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            return LanPublication.Unknown(e)
        }
        return try {
            publish(pin)
            LanPublication.Published(pin)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: retrofit2.HttpException) {
            if (e.code() == CONFLICT) LanPublication.Refused(e) else LanPublication.Unknown(e)
        } catch (e: Exception) {
            LanPublication.Unknown(e)
        }
    }

    private companion object {
        const val CONFLICT = 409
    }
}
