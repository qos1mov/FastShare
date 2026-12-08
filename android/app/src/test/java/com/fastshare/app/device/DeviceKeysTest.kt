package com.fastshare.app.device

import com.fastshare.app.preload.KeyWrap
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceKeysTest {
    private val serverPattern = Regex("^[A-Za-z0-9_-]+$")

    @Test fun publishedKeyMatchesTheServerPattern() = runBlocking {
        val sent = mutableListOf<String>()
        val keys = DeviceKeys({ KeyWrap.newKeyPair() }, { sent += it })
        keys.publishPublicKey()
        assertEquals(1, sent.size)
        assertTrue(sent[0], serverPattern.matches(sent[0]))
        assertTrue(sent[0].length in 16..1024)
    }

    @Test fun keysetIsLoadedOnceAndStable() = runBlocking {
        var loads = 0
        val sent = mutableListOf<String>()
        val keys = DeviceKeys({
            loads++
            KeyWrap.newKeyPair()
        }, { sent += it })
        keys.publishPublicKey()
        keys.publishPublicKey()
        assertEquals(1, loads)
        assertEquals(sent[0], sent[1])
    }

    @Test(expected = IOException::class)
    fun serverRejectionIsNotSwallowed() = runBlocking {
        DeviceKeys({ KeyWrap.newKeyPair() }, { throw IOException("409") }).publishPublicKey()
    }
}
