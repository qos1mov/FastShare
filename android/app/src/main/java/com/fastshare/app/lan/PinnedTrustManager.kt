package com.fastshare.app.lan

import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.X509TrustManager

/**
 * Trust for the direct LAN path: a peer is trusted only when the SHA-256 of its leaf certificate is
 * a pin the backend published for a paired device (first pin wins on the server). There is no CA and
 * no hostname: the pin is the identity. Validity dates are not checked because the certificate is
 * self-signed and pinned; a stale clock must not break a pinned peer. Anything else throws.
 */
class PinnedTrustManager(private val accepts: (pin: String) -> Boolean) : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = verify(chain)

    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = verify(chain)

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    private fun verify(chain: Array<out X509Certificate>?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("no certificate")
        if (!accepts(LanPin.of(leaf))) throw CertificateException("certificate does not match a published pin")
    }

    companion object {
        /** Client side: the one server pin the peer list shows for the device being dialled. */
        fun exactly(pin: String): PinnedTrustManager = PinnedTrustManager { LanPin.same(it, pin) }

        /** Server side: any pin in [pins], read at handshake time so a new pairing applies at once. */
        fun anyOf(pins: () -> Set<String>): PinnedTrustManager = PinnedTrustManager { actual -> pins().any { LanPin.same(actual, it) } }
    }
}
