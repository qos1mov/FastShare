package com.fastshare.app.preload

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class SuspendPreloadPortTest {
    @Test
    fun callsAreForwardedWithTheirArguments() {
        val reports = mutableListOf<Pair<String, Boolean>>()
        val port = SuspendPreloadPort(
            open = { id, part -> "$id/$part".byteInputStream() },
            claimCall = { id -> PreloadReceiver.Claimed("src-$id", "key-$id") },
            report = { id, saved -> reports += id to saved }
        )
        assertEquals("p1/full", port.openPart("p1", "full").readBytes().decodeToString())
        assertEquals(PreloadReceiver.Claimed("src-p1", "key-p1"), port.claim("p1"))
        port.reportResult("p1", false)
        assertEquals(listOf("p1" to false), reports)
    }

    @Test
    fun errorsAreNotSwallowed() {
        val port = SuspendPreloadPort(
            open = { _, _ -> throw IOException("offline") },
            claimCall = { throw IllegalStateException("409") },
            report = { _, _ -> throw IOException("offline") }
        )
        assertThrows(IOException::class.java) { port.openPart("p", "preview") }
        assertThrows(IllegalStateException::class.java) { port.claim("p") }
        assertThrows(IOException::class.java) { port.reportResult("p", true) }
    }
}
