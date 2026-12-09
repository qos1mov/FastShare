package com.fastshare.app.nearby

import com.fastshare.app.transfer.TransferIo
import java.io.ByteArrayInputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Two phones joined by a fake radio: every call on one link shows up as an event on the other. */
private class FakeLink(val me: String) : NearbyLink {
    lateinit var other: FakeLink
    val flow = MutableSharedFlow<LinkEvent>(extraBufferCapacity = 256)
    override val events: Flow<LinkEvent> = flow
    private val accepted = mutableSetOf<String>()
    private val files = HashMap<Long, String>()
    private var nextPayload = 1L
    val contents = HashMap<String, ByteArray>()
    val disconnects = mutableListOf<String>()
    val remote get() = "ep-${other.me}"
    var advertised = ""

    override fun start(advertisedName: String) {
        advertised = advertisedName
        other.flow.tryEmit(LinkEvent.Found("ep-$me", advertisedName))
    }

    fun seeOther() = flow.tryEmit(LinkEvent.Found(remote, other.advertised))

    override fun stop() = Unit

    override fun requestConnection(endpointId: String, advertisedName: String) {
        flow.tryEmit(LinkEvent.Initiated(remote, other.advertised, "4821", incoming = false))
        other.flow.tryEmit(LinkEvent.Initiated("ep-$me", advertisedName, "4821", incoming = true))
    }

    override fun accept(endpointId: String) {
        accepted += endpointId
        if (other.accepted.contains("ep-$me")) {
            flow.tryEmit(LinkEvent.Result(remote, true))
            other.flow.tryEmit(LinkEvent.Result("ep-$me", true))
        }
    }

    override fun reject(endpointId: String) {
        flow.tryEmit(LinkEvent.Result(remote, false))
        other.flow.tryEmit(LinkEvent.Result("ep-$me", false))
    }

    override fun disconnect(endpointId: String) {
        disconnects += endpointId
        flow.tryEmit(LinkEvent.Disconnected(remote))
        other.flow.tryEmit(LinkEvent.Disconnected("ep-$me"))
    }

    override fun sendBytes(endpointId: String, data: ByteArray) {
        other.flow.tryEmit(LinkEvent.Bytes("ep-$me", data))
    }

    override fun newFilePayload(contentUri: String): Long {
        val id = nextPayload++ + if (me == "B") 1000 else 0
        files[id] = contentUri
        return id
    }

    override fun sendFile(endpointId: String, payloadId: Long) {
        val bytes = contents.getValue(files.getValue(payloadId))
        other.flow.tryEmit(LinkEvent.FileDone("ep-$me", payloadId, true, { ByteArrayInputStream(bytes) }, {}))
        flow.tryEmit(LinkEvent.OutgoingDone(remote, payloadId, true))
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class NearbyEngineTest {
    private val photo = ByteArray(2048) { (it % 251).toByte() }
    private val photoSha = TransferIo.measure(ByteArrayInputStream(photo)).sha256

    private class Rig(scope: CoroutineScope, val photo: ByteArray) {
        val a = FakeLink("A")
        val b = FakeLink("B")
        var now = 1_000_000L
        val trustA = MemoryTrustedPeers()
        val trustB = MemoryTrustedPeers()
        val windows = mutableListOf<Long>()
        private var n = 0
        val engineA: NearbyEngine
        val engineB: NearbyEngine

        init {
            a.other = b
            b.other = a
            a.contents["content://photo/1"] = photo
            // "A" sorts before "B", so A is the phone that dials a known peer.
            engineA = NearbyEngine(
                scope, a, trustA, "A", "Phone A", { TransferIo.measure(ByteArrayInputStream(photo)) },
                clock = { now }, newId = { "id-${n++}" }, newSecret = { "secret-1" }
            )
            engineB = NearbyEngine(
                scope, b, trustB, "B", "Phone B", { TransferIo.measure(ByteArrayInputStream(photo)) },
                clock = { now }, newId = { "idb-${n++}" }, newSecret = { "secret-2" },
                onIncomingWindow = { windows += it }
            )
        }

        fun pair() {
            engineA.start()
            engineB.start()
            a.seeOther()
            b.seeOther()
            assertTrue(engineA.pair("B"))
            engineA.confirmPair(true)
            engineB.confirmPair(true)
        }
    }

    private fun TestScope.rig(block: suspend Rig.() -> Unit) {
        val scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler) + Job())
        try {
            val r = Rig(scope, photo)
            kotlinx.coroutines.runBlocking { r.block() }
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun pairingNeedsBothUsersAndStoresTheSameSecret() = runTest {
        rig {
            engineA.start()
            engineB.start()
            a.seeOther()
            assertEquals(listOf("B"), engineA.nearby.value.map { it.deviceId })
            assertTrue(engineA.pair("B"))
            // Both screens show the same digits before anything is trusted.
            assertEquals("4821", engineA.pairRequest.value?.digits)
            assertEquals("4821", engineB.pairRequest.value?.digits)
            assertNull(trustA.get("B"))
            engineA.confirmPair(true)
            assertTrue(engineA.peers.value.none { it.online })
            engineB.confirmPair(true)
            assertEquals("secret-1", trustA.get("B")?.secret)
            assertEquals("secret-1", trustB.get("A")?.secret)
            assertTrue(engineA.peers.value.single().online)
            assertTrue(engineB.peers.value.single().online)
            assertTrue(engineA.nearby.value.isEmpty())
        }
    }

    @Test
    fun rejectingThePairingTrustsNobody() = runTest {
        rig {
            engineA.start()
            engineB.start()
            a.seeOther()
            engineA.pair("B")
            engineA.confirmPair(true)
            engineB.confirmPair(false)
            assertTrue(trustA.all().isEmpty())
            assertTrue(trustB.all().isEmpty())
            assertTrue(engineA.peers.value.isEmpty())
        }
    }

    @Test
    fun releaseInsideTheWindowDeliversTheVerifiedPhoto() = runTest {
        rig {
            pair()
            val id = engineA.createHeld("content://photo/1", "p.jpg", "image/jpeg", "B")
            // B is told to switch to receiving the moment the photo is grabbed.
            assertTrue(windows.single() > NearbyEngine.WINDOW_MS)
            engineA.handLeft(id)
            assertEquals(2, windows.size)
            val got = engineB.release()
            assertNotNull(got)
            assertEquals(id, got!!.transferId)
            assertEquals(photoSha, got.sha256)
            assertEquals(photo.size.toLong(), got.size)
            assertTrue(got.open().readBytes().contentEquals(photo))
            assertEquals("A", got.fromDeviceId)
        }
    }

    @Test
    fun releaseBeforeTheHandLeftGetsNothingAndKeepsThePhoto() = runTest {
        rig {
            pair()
            val id = engineA.createHeld("content://photo/1", "p.jpg", "image/jpeg", "B")
            assertNull(engineB.release())
            engineA.handLeft(id)
            assertNotNull(engineB.release())
        }
    }

    @Test
    fun releaseAfterTheWindowGetsNothing() = runTest {
        rig {
            pair()
            val id = engineA.createHeld("content://photo/1", "p.jpg", "image/jpeg", "B")
            engineA.handLeft(id)
            now += NearbyEngine.WINDOW_MS + 1
            assertNull(engineB.release())
        }
    }

    @Test
    fun aPhotoIsDeliveredOnceAndACancelledOneNever() = runTest {
        rig {
            pair()
            val first = engineA.createHeld("content://photo/1", "p.jpg", "image/jpeg", "B")
            engineA.handLeft(first)
            assertNotNull(engineB.release())
            assertNull(engineB.release())
            val second = engineA.createHeld("content://photo/1", "p.jpg", "image/jpeg", "B")
            engineA.handLeft(second)
            engineA.cancel(second)
            assertNull(engineB.release())
        }
    }

    @Test
    fun aPeerThatIsNotConnectedCannotBeSentTo() = runTest {
        rig {
            engineA.start()
            engineB.start()
            var failed = false
            try {
                engineA.createHeld("content://photo/1", "p.jpg", "image/jpeg", "B")
            } catch (e: PeerOfflineException) {
                failed = true
            }
            assertTrue(failed)
            assertNull(engineB.release())
        }
    }

    @Test
    fun aPhoneWithTheWrongSecretIsDisconnected() = runTest {
        rig {
            pair()
            // B restarts and presents a different secret for A.
            trustB.put(Trusted("A", "Phone A", "forged"))
            b.flow.tryEmit(LinkEvent.Disconnected("ep-A"))
            a.flow.tryEmit(LinkEvent.Disconnected("ep-B"))
            a.flow.tryEmit(LinkEvent.Result("ep-B", true))
            b.flow.tryEmit(LinkEvent.Result("ep-A", true))
            assertTrue(a.disconnects.isNotEmpty() || b.disconnects.isNotEmpty())
            assertFalse(engineA.peers.value.single().online)
        }
    }

    @Test
    fun directSendArrivesAndReportsCompletion() = runTest {
        rig {
            pair()
            val seen = mutableListOf<Received>()
            val job = CoroutineScope(UnconfinedTestDispatcher(testScheduler)).launch { engineB.incoming.collect { seen += it } }
            engineA.send("content://photo/1", "p.jpg", "image/jpeg", "B")
            job.cancel()
            assertEquals(1, seen.size)
            assertEquals(photoSha, seen.single().sha256)
            assertTrue(seen.single().open().readBytes().contentEquals(photo))
        }
    }
}
