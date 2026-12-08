package com.fastshare.app.preload

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import kotlin.random.Random
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class ContentCipherTest {
    private val chunk = 16
    private val sealed = chunk + 16
    private val key = ContentCipher.newKey()
    private val h = ContentCipher.HEADER_BYTES

    private fun seal(plain: ByteArray, k: ByteArray = key): ByteArray {
        val out = ByteArrayOutputStream()
        ContentCipher.encrypt(k, ByteArrayInputStream(plain), out, chunk)
        return out.toByteArray()
    }

    private fun open(cipherText: ByteArray, k: ByteArray = key): ByteArray {
        val out = ByteArrayOutputStream()
        ContentCipher.decrypt(k, ByteArrayInputStream(cipherText), out)
        return out.toByteArray()
    }

    private fun flip(data: ByteArray, index: Int) {
        data[index] = (data[index].toInt() xor 1).toByte()
    }

    @Test
    fun roundTripForEverySizeAroundChunkBoundaries() {
        for (size in listOf(0, 1, chunk - 1, chunk, chunk + 1, 2 * chunk, 3 * chunk + 7)) {
            val plain = Random(size).nextBytes(size)
            val cipherText = seal(plain)
            val chunks = maxOf(1, (size + chunk - 1) / chunk)
            assertEquals("size $size", h + size + chunks * 16, cipherText.size)
            assertArrayEquals("size $size", plain, open(cipherText))
        }
    }

    @Test
    fun wrongKeyFails() {
        val cipherText = seal(Random(1).nextBytes(40))
        assertThrows(GeneralSecurityException::class.java) { open(cipherText, ContentCipher.newKey()) }
    }

    @Test
    fun tamperedChunkFails() {
        val cipherText = seal(Random(2).nextBytes(3 * chunk))
        flip(cipherText, h + sealed + 3)
        assertThrows(GeneralSecurityException::class.java) { open(cipherText) }
    }

    @Test
    fun droppingTheLastChunkFails() {
        val cipherText = seal(Random(3).nextBytes(3 * chunk))
        assertThrows(GeneralSecurityException::class.java) { open(cipherText.copyOf(cipherText.size - sealed)) }
    }

    @Test
    fun cuttingMidChunkFails() {
        val cipherText = seal(Random(4).nextBytes(3 * chunk))
        assertThrows(GeneralSecurityException::class.java) { open(cipherText.copyOf(cipherText.size - 5)) }
    }

    @Test
    fun swappedChunksFail() {
        val cipherText = seal(Random(5).nextBytes(3 * chunk))
        val swapped = cipherText.copyOf()
        System.arraycopy(cipherText, h, swapped, h + sealed, sealed)
        System.arraycopy(cipherText, h + sealed, swapped, h, sealed)
        assertThrows(GeneralSecurityException::class.java) { open(swapped) }
    }

    @Test
    fun tamperedHeaderFails() {
        val prefixFlipped = seal(Random(6).nextBytes(20))
        flip(prefixFlipped, 6)
        assertThrows(GeneralSecurityException::class.java) { open(prefixFlipped) }
        val magicFlipped = seal(Random(6).nextBytes(20))
        flip(magicFlipped, 0)
        assertThrows(GeneralSecurityException::class.java) { open(magicFlipped) }
    }

    @Test
    fun samePlaintextNeverGivesTheSameCiphertext() {
        val plain = Random(7).nextBytes(40)
        assertFalse(seal(plain).contentEquals(seal(plain)))
    }

    @Test
    fun keysOfTheWrongLengthAreRefused() {
        assertThrows(IllegalArgumentException::class.java) { seal(ByteArray(4), ByteArray(16)) }
    }

    @Test
    fun sealedSizeMatchesEncryptForEverySize() {
        for (chunkSize in intArrayOf(16, 64, 1024)) {
            for (n in listOf(0, 1, chunkSize - 1, chunkSize, chunkSize + 1, 3 * chunkSize, 3 * chunkSize + 5)) {
                val out = java.io.ByteArrayOutputStream()
                val written = ContentCipher.encrypt(key, java.io.ByteArrayInputStream(ByteArray(n)), out, chunkSize)
                org.junit.Assert.assertEquals(
                    "size $n chunk $chunkSize",
                    out.size().toLong(),
                    ContentCipher.sealedSize(n.toLong(), chunkSize)
                )
                org.junit.Assert.assertEquals(out.size().toLong(), written.toLong())
            }
        }
    }
}
