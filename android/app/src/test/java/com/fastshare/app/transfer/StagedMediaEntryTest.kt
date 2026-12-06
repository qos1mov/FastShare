package com.fastshare.app.transfer

import android.app.Application
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** API 26-28 path: nothing reaches MediaStore until a verified publish. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [34], application = Application::class)
class StagedMediaEntryTest {
    private val dir: File = Files.createTempDirectory("staged").toFile()
    private val bytes = ByteArray(200_000) { (it % 13).toByte() }

    private class RecordingPublisher(private val failWith: Exception? = null) : MediaPublisher {
        val inserted = mutableListOf<Triple<String, String, ByteArray>>()

        override fun insert(displayName: String, mimeType: String, source: File): String {
            failWith?.let { throw it }
            inserted += Triple(displayName, mimeType, source.readBytes())
            return "content://media/external/images/media/7"
        }
    }

    @After
    fun cleanUp() {
        dir.deleteRecursively()
    }

    private fun entry(publisher: MediaPublisher): Pair<StagedMediaEntry, File> {
        val temp = File.createTempFile("incoming-", ".part", dir)
        return StagedMediaEntry(temp, "a.jpg", "image/jpeg", publisher) to temp
    }

    @Test
    fun nothingIsInsertedWhileWritingAndPublishInsertsTheExactBytes() {
        val publisher = RecordingPublisher()
        val (e, temp) = entry(publisher)
        e.openOutput().use { it.write(bytes) }
        assertTrue("insert before publish", publisher.inserted.isEmpty())
        assertEquals("content://media/external/images/media/7", e.publish())
        assertEquals(1, publisher.inserted.size)
        val (name, mime, data) = publisher.inserted.single()
        assertEquals("a.jpg", name)
        assertEquals("image/jpeg", mime)
        assertArrayEquals(bytes, data)
        assertFalse("temp file left behind", temp.exists())
    }

    @Test
    fun discardDeletesTheTempFileAndNeverInserts() {
        val publisher = RecordingPublisher()
        val (e, temp) = entry(publisher)
        e.openOutput().use { it.write(bytes, 0, 1000) }
        e.discard()
        assertFalse(temp.exists())
        assertTrue(publisher.inserted.isEmpty())
    }

    @Test
    fun failedInsertStillDeletesTheTempFile() {
        val (e, temp) = entry(RecordingPublisher(IOException("disk full")))
        e.openOutput().use { it.write(bytes) }
        try {
            e.publish()
            fail("publish should rethrow")
        } catch (expected: IOException) {
            assertEquals("disk full", expected.message)
        }
        assertFalse(temp.exists())
    }

    @Test
    fun writerOnApi26And28StagesInsteadOfInserting() {
        val resolver = ApplicationProvider.getApplicationContext<Application>().contentResolver
        val staged = MediaStorePendingWriter(resolver, dir, Build.VERSION_CODES.P).begin("b.png", "image/png")
        assertTrue("API 28 must stage to a temp file", staged is StagedMediaEntry)
        assertEquals(1, dir.listFiles()!!.count { it.name.endsWith(".part") })
        staged.discard()
        assertEquals(0, dir.listFiles()!!.size)
        val oreo = MediaStorePendingWriter(resolver, dir, Build.VERSION_CODES.O).begin("c.png", "image/png")
        assertTrue("API 26 must stage to a temp file", oreo is StagedMediaEntry)
        oreo.discard()
    }
}
