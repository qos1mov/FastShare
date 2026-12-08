package com.fastshare.app.preload

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Build
import androidx.exifinterface.media.ExifInterface
import com.fastshare.app.gallery.GalleryImage
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/** Pure sizing rules for the preload preview (long edge at most [LONG_EDGE], never upscaled). */
object PreviewSize {
    const val LONG_EDGE = 512

    /** Largest power-of-two sample size that keeps the long edge at or above [target]. */
    fun sampleSize(width: Int, height: Int, target: Int = LONG_EDGE): Int {
        require(width > 0 && height > 0) { "empty image" }
        var s = 1
        while (maxOf(width, height) / (s * 2) >= target) s *= 2
        return s
    }

    fun scaled(width: Int, height: Int, target: Int = LONG_EDGE): Pair<Int, Int> {
        val long = maxOf(width, height)
        if (long <= target) return width to height
        val f = target.toDouble() / long
        return maxOf(1, Math.round(width * f).toInt()) to maxOf(1, Math.round(height * f).toInt())
    }

    fun degreesFor(exifOrientation: Int): Int = when (exifOrientation) {
        ExifInterface.ORIENTATION_ROTATE_90 -> 90
        ExifInterface.ORIENTATION_ROTATE_180 -> 180
        ExifInterface.ORIENTATION_ROTATE_270 -> 270
        else -> 0
    }
}

/**
 * Builds the small WebP preview sent first. Re-encoding pixels writes no EXIF, so location and
 * camera data never reach the preview; the original bytes travel unchanged as the full part.
 */
object PreviewEncoder {
    private const val QUALITY = 70

    fun photoOf(resolver: ContentResolver, image: GalleryImage): PreloadSender.Photo =
        PreloadSender.Photo(image.mimeType, encode(resolver, image.uri), image.sizeBytes) { open(resolver, image.uri) }

    fun encode(resolver: ContentResolver, uri: Uri): ByteArray {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open(resolver, uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("not a decodable image")
        val opts = BitmapFactory.Options().apply { inSampleSize = PreviewSize.sampleSize(bounds.outWidth, bounds.outHeight) }
        val decoded = open(resolver, uri).use { BitmapFactory.decodeStream(it, null, opts) } ?: throw IOException("decode failed")
        val degrees = open(resolver, uri).use {
            PreviewSize.degreesFor(ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL))
        }
        val (w, h) = PreviewSize.scaled(decoded.width, decoded.height)
        val matrix = Matrix().apply {
            postScale(w.toFloat() / decoded.width, h.toFloat() / decoded.height)
            postRotate(degrees.toFloat())
        }
        val shaped = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
        try {
            val out = ByteArrayOutputStream()
            if (!shaped.compress(webp(), QUALITY, out)) throw IOException("webp encode failed")
            return out.toByteArray()
        } finally {
            if (shaped !== decoded) shaped.recycle()
            decoded.recycle()
        }
    }

    private fun open(resolver: ContentResolver, uri: Uri): InputStream =
        resolver.openInputStream(uri) ?: throw FileNotFoundException(uri.toString())

    private fun webp(): Bitmap.CompressFormat =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) Bitmap.CompressFormat.WEBP_LOSSY else legacyWebp()

    // WEBP is deprecated from API 30 but it is the only WebP encoder on API 26-29.
    @Suppress("DEPRECATION")
    private fun legacyWebp(): Bitmap.CompressFormat = Bitmap.CompressFormat.WEBP
}
