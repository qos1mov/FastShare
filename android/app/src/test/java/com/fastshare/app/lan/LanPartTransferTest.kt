package com.fastshare.app.lan

import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.math.BigInteger
import java.net.InetAddress
import java.security.KeyPairGenerator
import java.util.Date
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Server and client over loopback: the pinned LAN path end to end, including who is refused. */
class LanPartTransferTest {
    @get:Rule val tmp = TemporaryFolder()

    private val servers = mutableListOf<LanPartServer>()
    private val id = "a".repeat(32)
    private val loopback: InetAddress = InetAddress.getLoopbackAddress()

    @After fun stopServers() = servers.forEach { it.close() }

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

    private fun serve(
        identity: LanIdentity,
        pins: () -> Set<String>,
        parts: Map<Pair<String, LanPartProtocol.Part>, File>,
        errors: MutableList<Throwable> = mutableListOf()
    ): LanPartServer {
        val server = LanPartServer(
            identity = identity,
            trustedPins = pins,
            part = { pid, p -> parts[pid to p] },
            onError = { errors += it },
            bindAddress = loopback
        )
        servers += server
        server.start()
        return server
    }

    private fun file(name: String, bytes: ByteArray): File = tmp.newFile(name).apply { writeBytes(bytes) }

    @Test fun aPairedPeerPullsTheExactCiphertext() {
        val source = identity()
        val receiver = identity()
        val cipher = ByteArray(200_000) { (it * 31).toByte() }
        val server = serve(source, { setOf(receiver.pin) }, mapOf((id to LanPartProtocol.Part.FULL) to file("full.bin", cipher)))
        val got = LanPartClient(receiver)
            .open(loopback, server.port, source.pin, id, LanPartProtocol.Part.FULL)
            ?.use { it.readBytes() }
        assertArrayEquals(cipher, got)
    }

    @Test fun previewAndFullAreSeparateParts() {
        val source = identity()
        val receiver = identity()
        val preview = ByteArray(64) { 7 }
        val full = ByteArray(512) { 9 }
        val server = serve(
            source,
            { setOf(receiver.pin) },
            mapOf(
                (id to LanPartProtocol.Part.PREVIEW) to file("p.bin", preview),
                (id to LanPartProtocol.Part.FULL) to file("f.bin", full)
            )
        )
        val client = LanPartClient(receiver)
        assertArrayEquals(preview, client.open(loopback, server.port, source.pin, id, LanPartProtocol.Part.PREVIEW)?.use { it.readBytes() })
        assertArrayEquals(full, client.open(loopback, server.port, source.pin, id, LanPartProtocol.Part.FULL)?.use { it.readBytes() })
    }

    @Test fun aPartTheSourceDoesNotHoldIsNotFoundNotAnError() {
        val source = identity()
        val receiver = identity()
        val server = serve(source, { setOf(receiver.pin) }, emptyMap())
        val got = LanPartClient(receiver).open(loopback, server.port, source.pin, id, LanPartProtocol.Part.FULL)
        assertNull(got)
    }

    @Test fun aWrongServerPinGetsNoBytes() {
        val source = identity()
        val receiver = identity()
        val impostorPin = identity().pin
        val server = serve(source, { setOf(receiver.pin) }, mapOf((id to LanPartProtocol.Part.FULL) to file("f.bin", ByteArray(32))))
        assertThrows(IOException::class.java) {
            LanPartClient(receiver).open(loopback, server.port, impostorPin, id, LanPartProtocol.Part.FULL)
        }
    }

    @Test fun anUnpairedClientIsRefusedByTheServer() {
        val source = identity()
        val stranger = identity()
        val errors = mutableListOf<Throwable>()
        val parts = mapOf((id to LanPartProtocol.Part.FULL) to file("f.bin", ByteArray(32)))
        val server = serve(source, { setOf(identity().pin) }, parts, errors)
        assertThrows(IOException::class.java) {
            LanPartClient(stranger).open(loopback, server.port, source.pin, id, LanPartProtocol.Part.FULL)?.use { it.readBytes() }
        }
    }

    @Test fun aPinAddedAfterTheServerStartedIsAcceptedAtOnce() {
        val source = identity()
        val late = identity()
        val pins = mutableSetOf<String>()
        val cipher = ByteArray(128) { 3 }
        val server = serve(source, { pins.toSet() }, mapOf((id to LanPartProtocol.Part.FULL) to file("f.bin", cipher)))
        assertThrows(IOException::class.java) {
            LanPartClient(late).open(loopback, server.port, source.pin, id, LanPartProtocol.Part.FULL)?.use { it.readBytes() }
        }
        pins += late.pin
        assertArrayEquals(
            cipher,
            LanPartClient(late).open(loopback, server.port, source.pin, id, LanPartProtocol.Part.FULL)?.use {
                it.readBytes()
            }
        )
    }

    @Test fun aPeerWithoutAPublishedPinIsNeverDialled() {
        val receiver = identity()
        val client = LanPartClient(receiver)
        for (bad in listOf(null, "", "abc", "A".repeat(64))) {
            assertThrows(LanProtocolException::class.java) {
                client.open(loopback, 1, bad, id, LanPartProtocol.Part.FULL)
            }
        }
        assertThrows(LanProtocolException::class.java) {
            client.open(loopback, 1, identity().pin, "not-an-id", LanPartProtocol.Part.FULL)
        }
    }

    @Test fun theServerStopsListeningAfterClose() {
        val source = identity()
        val receiver = identity()
        val server = serve(source, { setOf(receiver.pin) }, mapOf((id to LanPartProtocol.Part.FULL) to file("f.bin", ByteArray(16))))
        val port = server.port
        server.close()
        assertEquals(-1, server.port)
        assertThrows(IOException::class.java) {
            LanPartClient(receiver).open(loopback, port, source.pin, id, LanPartProtocol.Part.FULL)
        }
    }

    @Test fun requestFramesRoundTripAndGarbageIsRejected() {
        val out = java.io.ByteArrayOutputStream()
        LanPartProtocol.writeRequest(out, LanPartProtocol.Request(id, LanPartProtocol.Part.FULL))
        assertEquals(
            LanPartProtocol.Request(id, LanPartProtocol.Part.FULL),
            LanPartProtocol.readRequest(ByteArrayInputStream(out.toByteArray()))
        )
        assertNull(LanPartProtocol.readRequest(ByteArrayInputStream(ByteArray(0))))
        assertNull(LanPartProtocol.readRequest(ByteArrayInputStream("garbage".toByteArray())))
        val badPart = out.toByteArray().also { it[it.size - 1] = 9 }
        assertNull(LanPartProtocol.readRequest(ByteArrayInputStream(badPart)))
        val badId = java.io.ByteArrayOutputStream()
        LanPartProtocol.writeRequest(badId, LanPartProtocol.Request(id, LanPartProtocol.Part.PREVIEW))
        val bytes = badId.toByteArray().also { it[6] = 'Z'.code.toByte() }
        assertNull(LanPartProtocol.readRequest(ByteArrayInputStream(bytes)))
        assertThrows(IllegalArgumentException::class.java) {
            LanPartProtocol.writeRequest(java.io.ByteArrayOutputStream(), LanPartProtocol.Request("short", LanPartProtocol.Part.FULL))
        }
    }

    @Test fun unknownStatusAndNegativeLengthAreProtocolErrors() {
        assertNull(LanPartProtocol.readFoundLength(ByteArrayInputStream(byteArrayOf(LanPartProtocol.STATUS_NOT_FOUND.toByte()))))
        assertNull(LanPartProtocol.readFoundLength(ByteArrayInputStream(byteArrayOf(LanPartProtocol.STATUS_BAD_REQUEST.toByte()))))
        assertThrows(LanProtocolException::class.java) {
            LanPartProtocol.readFoundLength(ByteArrayInputStream(byteArrayOf(99)))
        }
        val negative = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(negative).apply {
            writeByte(LanPartProtocol.STATUS_FOUND)
            writeLong(-1L)
        }
        assertThrows(LanProtocolException::class.java) {
            LanPartProtocol.readFoundLength(ByteArrayInputStream(negative.toByteArray()))
        }
        assertTrue(LanPartProtocol.isValidId(id))
    }

    private companion object {
        const val DAY_MS = 86_400_000L
    }
}
