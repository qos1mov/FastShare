package com.fastshare.app.lan

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LanPathTest {
    private val id = "c".repeat(32)
    private val source = "dev-source"
    private val pin = "a".repeat(64)
    private val address: InetAddress = InetAddress.getByName("192.168.1.7")
    private val peers = LanPeers()
    private val dialled = mutableListOf<Pair<LanPeer, String>>()
    private val path = LanPath(peers) { peer, p, _, _ ->
        dialled += peer to p
        ByteArrayInputStream(byteArrayOf(1)) as InputStream
    }

    private fun ready() {
        path.enabled = true
        path.updatePins(mapOf(source to pin))
        path.onOffer(id, source)
        peers.put(source, address, 4242)
    }

    @Test
    fun theSourceIsDialledWithItsBackendPin() {
        ready()

        val stream = path.fetch(id, LanPartProtocol.Part.FULL)

        assertTrue(stream != null)
        assertEquals(1, dialled.size)
        assertEquals(pin, dialled[0].second)
        assertEquals(4242, dialled[0].first.port)
        assertEquals(address, dialled[0].first.address)
    }

    @Test
    fun nothingIsDialledBeforeTheOwnPinIsPublished() {
        ready()
        path.enabled = false

        assertNull(path.fetch(id, LanPartProtocol.Part.FULL))
        assertTrue(dialled.isEmpty())
    }

    @Test
    fun anUnknownSourceAnUnpairedSourceOrAnUnseenPeerIsNeverDialled() {
        ready()
        assertNull(path.fetch("d".repeat(32), LanPartProtocol.Part.FULL))

        path.updatePins(emptyMap())
        assertNull(path.fetch(id, LanPartProtocol.Part.FULL))

        path.updatePins(mapOf(source to pin))
        peers.remove(source)
        assertNull(path.fetch(id, LanPartProtocol.Part.FULL))

        assertTrue(dialled.isEmpty())
    }

    @Test
    fun aDiscardedPreloadIsForgotten() {
        ready()
        path.onDiscard(id)

        assertNull(path.fetch(id, LanPartProtocol.Part.PREVIEW))
        assertTrue(dialled.isEmpty())
    }

    @Test
    fun invalidOrMissingPinsAreNotTrustedAndRemovedDevicesAreDropped() {
        path.updatePins(mapOf("a" to pin, "b" to "not-a-pin", "c" to null))
        assertEquals(setOf(pin), path.trustedPins())
        assertTrue(path.isPaired("a"))
        assertTrue(!path.isPaired("b") && !path.isPaired("c"))

        path.updatePins(mapOf("z" to "b".repeat(64)))
        assertEquals(setOf("b".repeat(64)), path.trustedPins())
        assertTrue(!path.isPaired("a"))
    }
}
