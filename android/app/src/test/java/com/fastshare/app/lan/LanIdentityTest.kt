package com.fastshare.app.lan

import java.io.IOException
import java.math.BigInteger
import java.net.InetAddress
import java.security.KeyPairGenerator
import java.util.Date
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.HttpException
import retrofit2.Response

class LanIdentityTest {
    private fun identity(): LanIdentity {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val name = X500Name("CN=FastShare LAN")
        val now = System.currentTimeMillis()
        val holder = JcaX509v3CertificateBuilder(
            name,
            BigInteger.valueOf(now),
            Date(now - DAY_MS),
            Date(now + 365 * DAY_MS),
            name,
            pair.public
        ).build(JcaContentSignerBuilder("SHA256withECDSA").build(pair.private))
        return LanIdentity(pair.private, JcaX509CertificateConverter().getCertificate(holder))
    }

    @Test fun pinIsTheCertificateDigestAndStableAcrossCalls() {
        val id = identity()
        assertEquals(LanPin.of(id.certificate), id.pin)
        assertEquals(id.pin, id.pin)
        assertTrue(LanPin.isValid(id.pin))
        assertNotEquals(id.pin, identity().pin)
    }

    /** The context must present the certificate peers pinned, both as server and as client. */
    @Test fun theIdentityServesAndDialsWithItsOwnCertificate() {
        val server = identity()
        val client = identity()
        val loopback = InetAddress.getLoopbackAddress()
        val listener = server.sslContext(PinnedTrustManager.anyOf { setOf(client.pin) })
            .serverSocketFactory.createServerSocket(0, 1, loopback) as SSLServerSocket
        listener.needClientAuth = true
        listener.soTimeout = TIMEOUT_MS
        var seenClientPin: String? = null
        val served = thread {
            runCatching {
                (listener.accept() as SSLSocket).use { s ->
                    s.startHandshake()
                    val peer = s.session.peerCertificates.first() as java.security.cert.X509Certificate
                    seenClientPin = LanPin.of(peer)
                    s.outputStream.write("ok\n".toByteArray())
                    s.outputStream.flush()
                }
            }
        }
        try {
            val read = (
                client.sslContext(PinnedTrustManager.exactly(server.pin))
                    .socketFactory.createSocket(loopback, listener.localPort) as SSLSocket
                ).use { s ->
                s.soTimeout = TIMEOUT_MS
                s.startHandshake()
                val peer = s.session.peerCertificates.first() as java.security.cert.X509Certificate
                assertEquals(server.pin, LanPin.of(peer))
                s.inputStream.bufferedReader().readLine()
            }
            assertEquals("ok", read)
        } finally {
            served.join(TIMEOUT_MS.toLong())
            listener.close()
        }
        assertEquals(client.pin, seenClientPin)
    }

    private fun publisher(id: LanIdentity = identity(), publish: suspend (String) -> Unit) = LanPublisher({ id }, publish)

    @Test fun aPublishedPinIsReportedWithItsValue() {
        val id = identity()
        val sent = mutableListOf<String>()
        val r = runBlocking { publisher(id) { sent += it }.publishPin() }
        assertEquals(LanPublisher.LanPublication.Published(id.pin), r)
        assertEquals(listOf(id.pin), sent)
    }

    @Test fun aDifferentPinAlreadyOnTheServerIsRefusedNotRetriedForever() {
        val conflict = HttpException(Response.error<Unit>(409, "".toResponseBody("text/plain".toMediaType())))
        val r = runBlocking { publisher { throw conflict }.publishPin() }
        assertTrue(r is LanPublisher.LanPublication.Refused)
        assertEquals(conflict, (r as LanPublisher.LanPublication.Refused).error)
    }

    @Test fun offlineAndServerErrorsStayUnknown() {
        val offline = IOException("offline")
        assertEquals(
            LanPublisher.LanPublication.Unknown(offline),
            runBlocking { publisher { throw offline }.publishPin() }
        )
        val boom = HttpException(Response.error<Unit>(500, "".toResponseBody("text/plain".toMediaType())))
        val r = runBlocking { publisher { throw boom }.publishPin() }
        assertTrue(r is LanPublisher.LanPublication.Unknown)
    }

    @Test fun anIdentityThatCannotBeBuiltNeverPublishes() {
        val boom = IllegalStateException("keystore locked")
        var called = false
        val p = LanPublisher({ throw boom }, { called = true })
        val r = runBlocking { p.publishPin() }
        assertEquals(LanPublisher.LanPublication.Unknown(boom), r)
        assertEquals(false, called)
    }

    private companion object {
        const val DAY_MS = 86_400_000L
        const val TIMEOUT_MS = 5_000
    }
}
