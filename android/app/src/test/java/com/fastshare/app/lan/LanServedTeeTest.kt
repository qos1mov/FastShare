package com.fastshare.app.lan

import com.fastshare.app.preload.PreloadCache
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class LanServedTeeTest {
    private val cache = PreloadCache(Files.createTempDirectory("tee").toFile())
    private val served = LanServedParts(cache)
    private val id = "0123456789abcdef0123456789abcdef"
    private val bytes = ByteArray(10_000) { (it * 7).toByte() }

    @Test
    fun theUploadAndTheServedCopyGetTheSameBytes() {
        val upload = ByteArrayOutputStream()

        served.tee(id, PreloadCache.FULL, upload) { it.write(bytes) }

        assertArrayEquals(bytes, upload.toByteArray())
        assertArrayEquals(bytes, served.open(id, LanPartProtocol.Part.FULL)!!.readBytes())
    }

    @Test
    fun aHalfWrittenPartIsNeverServedAndTheUploadErrorPropagates() {
        val failing = object : OutputStream() {
            var n = 0

            override fun write(b: Int) {
                if (++n > 100) throw IOException("socket closed")
            }
        }

        assertThrows(IOException::class.java) {
            served.tee(id, PreloadCache.FULL, failing) { out -> bytes.forEach { out.write(it.toInt()) } }
        }
        assertNull(served.open(id, LanPartProtocol.Part.FULL))
    }

    @Test
    fun aCopyThatCannotBeKeptLeavesTheUploadIntact() {
        val upload = ByteArrayOutputStream()

        served.tee("../../escape", PreloadCache.FULL, upload) { it.write(bytes) }

        assertArrayEquals(bytes, upload.toByteArray())
        assertNull(served.open("../../escape", LanPartProtocol.Part.FULL))
    }
}
