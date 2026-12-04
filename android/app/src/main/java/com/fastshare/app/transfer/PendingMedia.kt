package com.fastshare.app.transfer

import android.content.ContentResolver
import android.content.ContentValues
import android.os.Build
import android.provider.MediaStore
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

/** MediaStore implementation: IS_PENDING=1 on API 29+, cleared only on publish. */
class MediaStorePendingWriter(private val resolver: ContentResolver) : PendingMediaWriter {
    override fun begin(displayName: String, mimeType: String): PendingMediaEntry {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(MediaStore.Images.Media.MIME_TYPE, mimeType)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/FastShare")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
        }
        val target = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException("MediaStore insert failed")
        return object : PendingMediaEntry {
            override fun openOutput(): OutputStream =
                resolver.openOutputStream(target) ?: throw IllegalStateException("cannot open destination")

            override fun publish(): String {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    resolver.update(target, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                }
                return target.toString()
            }

            override fun discard() {
                resolver.delete(target, null, null)
            }
        }
    }
}
