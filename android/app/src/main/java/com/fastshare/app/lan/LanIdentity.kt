package com.fastshare.app.lan

import java.net.Socket
import java.security.Principal
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager

/**
 * This device's LAN TLS identity: one self-signed certificate whose SHA-256 is the pin peers see in
 * the device list. The private key never leaves the device and is never published.
 *
 * Both roles use mTLS, so the same identity serves and dials. [sslContext] builds a context that
 * presents this certificate and trusts only what [trust] accepts (a published pin).
 *
 * The key object is handed to TLS as it is ([keyManager]). An Android Keystore key cannot be
 * exported (getEncoded() is null), so copying it into an in-memory PKCS12 store fails on a real
 * phone; the key manager never touches the key material, the TLS provider signs with the key itself.
 */
class LanIdentity(val privateKey: PrivateKey, val certificate: X509Certificate) {
    /** The value published with PUT /api/v1/devices/me/tls-pin. */
    val pin: String by lazy { LanPin.of(certificate) }

    val keyManager: X509ExtendedKeyManager = FixedKeyManager(privateKey, certificate)

    fun sslContext(trust: PinnedTrustManager): SSLContext =
        SSLContext.getInstance(PROTOCOL).apply { init(arrayOf(keyManager), arrayOf(trust), SecureRandom()) }

    companion object {
        const val ALIAS = "fastshare_lan"
        const val PROTOCOL = "TLSv1.2"
    }
}

/** One key, one certificate, one alias; offered only for the key's own algorithm. */
private class FixedKeyManager(private val key: PrivateKey, private val cert: X509Certificate) : X509ExtendedKeyManager() {
    private val alias = LanIdentity.ALIAS

    // JSSE asks for "EC", Conscrypt may ask for "EC_EC"; both mean an EC certificate.
    private fun matches(keyType: String?): Boolean = keyType == null ||
        keyType.equals(key.algorithm, ignoreCase = true) ||
        (key.algorithm.equals("EC", ignoreCase = true) && keyType.startsWith("EC", ignoreCase = true))

    private fun anyMatch(keyTypes: Array<out String>?): Boolean = keyTypes == null || keyTypes.any { matches(it) }

    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
        if (matches(keyType)) arrayOf(alias) else null

    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?): String? =
        alias.takeIf { anyMatch(keyType) }

    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? =
        if (matches(keyType)) arrayOf(alias) else null

    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? =
        alias.takeIf { matches(keyType) }

    override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?): String? =
        alias.takeIf { anyMatch(keyType) }

    override fun chooseEngineServerAlias(keyType: String?, issuers: Array<out Principal>?, engine: SSLEngine?): String? =
        alias.takeIf { matches(keyType) }

    override fun getCertificateChain(alias: String?): Array<X509Certificate>? = if (alias == this.alias) arrayOf(cert) else null

    override fun getPrivateKey(alias: String?): PrivateKey? = if (alias == this.alias) key else null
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
