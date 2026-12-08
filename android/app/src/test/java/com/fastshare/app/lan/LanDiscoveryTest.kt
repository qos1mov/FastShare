package com.fastshare.app.lan

import java.net.InetAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LanDiscoveryTest {
    private val address: InetAddress = InetAddress.getByName("192.168.1.42")
    private val id = "dev-a"

    @Test fun aSeenPeerIsReturnedWithItsAddressAndPort() {
        val peers = LanPeers({ 1_000 })
        peers.put(id, address, 5555)
        val peer = peers.get(id)
        assertNotNull(peer)
        assertEquals(LanPeer(id, address, 5555, 1_000), peer)
        assertEquals(1, peers.size())
    }

    @Test fun anEntryOlderThanTheTtlIsGoneAndDropped() {
        var now = 0L
        val peers = LanPeers({ now }, ttlMs = 100)
        peers.put(id, address, 5555)
        now = 99
        assertNotNull(peers.get(id))
        now = 100
        assertNull(peers.get(id))
        assertEquals(0, peers.size())
    }

    @Test fun aLaterSightingRefreshesTheEntry() {
        var now = 0L
        val peers = LanPeers({ now }, ttlMs = 100)
        peers.put(id, address, 5555)
        now = 90
        peers.put(id, address, 6666)
        now = 150
        assertEquals(6666, peers.get(id)?.port)
    }

    @Test fun lostAndClearedPeersAreNotDialled() {
        val peers = LanPeers({ 0 })
        peers.put(id, address, 5555)
        peers.remove(id)
        assertNull(peers.get(id))
        peers.put(id, address, 5555)
        peers.clear()
        assertNull(peers.get(id))
        assertEquals(0, peers.size())
    }

    @Test fun unusableAdvertisementsAreIgnored() {
        val peers = LanPeers({ 0 })
        peers.put("", address, 5555)
        peers.put(id, address, 0)
        peers.put(id, address, -1)
        assertEquals(0, peers.size())
        assertNull(peers.get(id))
    }

    @Test fun anUnknownPeerIsNull() {
        assertNull(LanPeers({ 0 }).get("nobody"))
    }

    @Test fun serviceNamesCarryOnlyTheDeviceId() {
        assertEquals("fastshare-$id", LanService.nameFor(id))
        assertEquals(id, LanService.deviceIdOf(LanService.nameFor(id)))
        // NSD renames a conflicting service; the suffix must not change the id.
        assertEquals(id, LanService.deviceIdOf("fastshare-$id (2)"))
        assertEquals("_fastshare._tcp", LanService.TYPE)
    }

    @Test fun foreignServiceNamesAreNotOurs() {
        for (name in listOf("", "printer", "fastshare", "fastshare-", "fastshare- ", "other-$id")) {
            assertNull(name, LanService.deviceIdOf(name))
        }
    }
}
