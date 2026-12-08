package com.fastshare.app.lan

import java.math.BigInteger
import java.net.InetAddress
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PinnedTlsTest {
    private class Identity(val key: PrivateKey, val cert: X509Certificate) {
        val pin = LanPin.of(cert)

        fun context(trust: PinnedTrustManager): SSLContext {
            val store = KeyStore.getInstance("PKCS12").apply {
                load(null, null)
                setKeyEntry("lan", key, STORE_SECRET, arrayOf(cert))
            }
            val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply { init(store, STORE_SECRET) }
            return SSLContext.getInstance("TLSv1.3").apply { init(kmf.keyManagers, arrayOf(trust), SecureRandom()) }
        }
    }

    private fun identity(): Identity {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val name = X500Name("CN=fastshare-lan")
        val now = System.currentTimeMillis()
        val holder = JcaX509v3CertificateBuilder(
            name,
            BigInteger.valueOf(now),
            Date(now - DAY_MS),
            Date(now + 365 * DAY_MS),
            name,
            pair.public
        ).build(JcaContentSignerBuilder("SHA256withECDSA").build(pair.private))
        return Identity(pair.private, JcaX509CertificateConverter().getCertificate(holder))
    }

    /** One real mTLS exchange over loopback; returns what the client read, or its failure. */
    private fun exchange(
        server: Identity,
        serverTrust: PinnedTrustManager,
        client: Identity,
        clientTrust: PinnedTrustManager
    ): Result<String?> {
        val loopback = InetAddress.getLoopbackAddress()
        val listener = server.context(serverTrust).serverSocketFactory.createServerSocket(0, 1, loopback) as SSLServerSocket
        listener.needClientAuth = true
        listener.soTimeout = TIMEOUT_MS
        val served = thread {
            runCatching {
                (listener.accept() as SSLSocket).use { s ->
                    s.startHandshake()
                    s.outputStream.write("hello\n".toByteArray())
                    s.outputStream.flush()
                }
            }
        }
        try {
            return runCatching {
                (client.context(clientTrust).socketFactory.createSocket(loopback, listener.localPort) as SSLSocket).use { s ->
                    s.soTimeout = TIMEOUT_MS
                    s.startHandshake()
                    s.inputStream.bufferedReader().readLine()
                }
            }
        } finally {
            served.join(TIMEOUT_MS.toLong())
            listener.close()
        }
    }

    @Test fun matchingPinsOnBothSidesDeliverBytes() {
        val a = identity()
        val b = identity()
        val r = exchange(a, PinnedTrustManager.anyOf { setOf(b.pin) }, b, PinnedTrustManager.exactly(a.pin))
        assertEquals("hello", r.getOrThrow())
    }

    @Test fun wrongServerPinIsRejectedBeforeAnyByte() {
        val a = identity()
        val b = identity()
        val impostor = identity()
        val r = exchange(impostor, PinnedTrustManager.anyOf { setOf(b.pin) }, b, PinnedTrustManager.exactly(a.pin))
        assertTrue(r.exceptionOrNull() is SSLHandshakeException)
    }

    @Test fun clientWithAnUnpublishedCertificateGetsNothing() {
        val a = identity()
        val b = identity()
        val stranger = identity()
        val r = exchange(a, PinnedTrustManager.anyOf { setOf(b.pin) }, stranger, PinnedTrustManager.exactly(a.pin))
        assertNotEquals("hello", r.getOrNull())
    }

    @Test fun emptyChainAndMalformedPinsAreRefused() {
        val a = identity()
        val tm = PinnedTrustManager.exactly(a.pin)
        assertThrows(CertificateException::class.java) { tm.checkServerTrusted(emptyArray(), "EC") }
        assertThrows(CertificateException::class.java) { tm.checkServerTrusted(null, "EC") }
        val upper = PinnedTrustManager.exactly(a.pin.uppercase())
        assertThrows(CertificateException::class.java) { upper.checkServerTrusted(arrayOf(a.cert), "EC") }
        tm.checkServerTrusted(arrayOf(a.cert), "EC")
        tm.checkClientTrusted(arrayOf(a.cert), "EC")
        assertEquals(0, tm.acceptedIssuers.size)
    }

    @Test fun pinFormatTable() {
        val good = "0123456789abcdef".repeat(4)
        assertTrue(LanPin.isValid(good))
        for (bad in listOf(null, "", good.dropLast(1), good + "0", good.uppercase(), "g" + good.drop(1))) {
            assertFalse("$bad", LanPin.isValid(bad))
            assertFalse("$bad", LanPin.same(good, bad))
        }
        assertTrue(LanPin.same(good, good))
        assertEquals(64, LanPin.of(identity().cert).length)
    }

    private companion object {
        const val DAY_MS = 86_400_000L
        const val TIMEOUT_MS = 5_000
        val STORE_SECRET = "test-only".toCharArray()
    }
}
