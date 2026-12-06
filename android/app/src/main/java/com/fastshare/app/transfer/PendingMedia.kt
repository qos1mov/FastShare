package com.fastshare.app.transfer

import android.content.ContentResolver
import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream

/**
 * A photo being written before it becomes visible in the gallery.
 * [publish] makes it visible; [discard] removes every trace of it (audit T3).
 */
interface PendingMediaEntry {
    fun openOutput(): OutputStream

    /** Makes the entry visible and returns its content URI as a string. */
    fun publish(): String

    fun discard()
}

fun interface PendingMediaWriter {
    fun begin(displayName: String, mimeType: String): PendingMediaEntry
}

/** Inserts a finished file into the gallery and returns its content URI as a string. */
fun interface MediaPublisher {
    fun insert(displayName: String, mimeType: String, source: File): String
}

/**
 * API 26-28 have no IS_PENDING, so a MediaStore row is visible in the gallery while it is written.
 * The bytes go to a private temp file instead and reach MediaStore only in [publish];
 * [discard] deletes the temp file, so a failed or cancelled download never shows up.
 */
class StagedMediaEntry(
    private val temp: File,
    private val displayName: String,
    private val mimeType: String,
    private val publisher: MediaPublisher
) : PendingMediaEntry {
    override fun openOutput(): OutputStream = FileOutputStream(temp)

    override fun publish(): String {
        try {
            return publisher.insert(displayName, mimeType, temp)
        } finally {
            temp.delete()
        }
    }

    override fun discard() {
        temp.delete()
    }
}

/**
 * MediaStore implementation. API 29+: IS_PENDING=1, cleared only on publish.
 * API 26-28: a [StagedMediaEntry] in [stagingDir], inserted into MediaStore on publish.
 */
class MediaStorePendingWriter(
    private val resolver: ContentResolver,
    private val stagingDir: File = File(System.getProperty("java.io.tmpdir") ?: "."),
    private val sdkInt: Int = Build.VERSION.SDK_INT
) : PendingMediaWriter {
    override fun begin(displayName: String, mimeType: String): PendingMediaEntry {
        if (sdkInt < Build.VERSION_CODES.Q) {
            stagingDir.mkdirs()
            val temp = File.createTempFile("incoming-", ".part", stagingDir)
            return StagedMediaEntry(temp, displayName, mimeType, ::insertFinished)
        }
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/FastShare")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val target = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("MediaStore insert failed")
        return object : PendingMediaEntry {
            override fun openOutput(): OutputStream =
                resolver.openOutputStream(target) ?: throw IllegalStateException("cannot open destination")

            override fun publish(): String {
                resolver.update(target, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                return target.toString()
            }

            override fun discard() {
                resolver.delete(target, null, null)
            }
        }
    }

    /** API 26-28 publish: insert the row and copy the verified temp file into it; a failed copy removes the row. */
    private fun insertFinished(displayName: String, mimeType: String, source: File): String {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
        }
        val target = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("MediaStore insert failed")
        try {
            val out = resolver.openOutputStream(target) ?: throw IllegalStateException("cannot open destination")
            out.use { o -> source.inputStream().use { it.copyTo(o, TransferIo.BUFFER_BYTES) } }
        } catch (e: Exception) {
            runCatching { resolver.delete(target, null, null) }
            throw e
        }
        return target.toString()
    }
}
