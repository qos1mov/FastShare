package com.fastshare.app.gallery

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class GalleryImage(
    val id: Long,
    val uri: Uri,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
)

/**
 * Paged MediaStore reader. On API 30+ the page is requested with
 * QUERY_ARG_LIMIT/OFFSET; below that the cursor is windowed. Only metadata is
 * read here; thumbnails are decoded at a fixed small size by the UI (audit U2).
 */
class GalleryRepository(private val context: Context) {
    suspend fun loadPage(offset: Int, limit: Int = PAGE_SIZE): List<GalleryImage> = withContext(Dispatchers.IO) {
        val resolver = context.contentResolver
        val collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.MIME_TYPE,
            MediaStore.Images.Media.SIZE,
        )
        val paged = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val cursor = if (paged) {
            val args = Bundle().apply {
                putStringArray(ContentResolver.QUERY_ARG_SORT_COLUMNS, arrayOf(MediaStore.Images.Media.DATE_ADDED))
                putInt(ContentResolver.QUERY_ARG_SORT_DIRECTION, ContentResolver.QUERY_SORT_DIRECTION_DESCENDING)
                putInt(ContentResolver.QUERY_ARG_LIMIT, limit)
                putInt(ContentResolver.QUERY_ARG_OFFSET, offset)
            }
            resolver.query(collection, projection, args, null)
        } else {
            resolver.query(collection, projection, null, null, "${MediaStore.Images.Media.DATE_ADDED} DESC")
        }
        val result = ArrayList<GalleryImage>(limit)
        cursor?.use { c ->
            val start = if (paged) 0 else offset
            if (!c.moveToPosition(start)) return@use
            val idCol = c.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
            val nameCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
            val mimeCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.MIME_TYPE)
            val sizeCol = c.getColumnIndexOrThrow(MediaStore.Images.Media.SIZE)
            do {
                val id = c.getLong(idCol)
                result.add(
                    GalleryImage(
                        id = id,
                        uri = ContentUris.withAppendedId(collection, id),
                        displayName = c.getString(nameCol) ?: "photo_$id",
                        mimeType = c.getString(mimeCol) ?: "image/jpeg",
                        sizeBytes = c.getLong(sizeCol),
                    ),
                )
            } while (result.size < limit && c.moveToNext())
        }
        result
    }

    companion object {
        const val PAGE_SIZE = 120
    }
}
