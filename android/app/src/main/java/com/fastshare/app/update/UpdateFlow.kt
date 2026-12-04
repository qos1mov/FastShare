package com.fastshare.app.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.fastshare.app.R
import com.fastshare.app.ui.update.UpdateProgress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Authenticator
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/**
 * Download, verify and hand an update to the system installer.
 *
 * The download client is derived from the app client (same pool and TLS) with every
 * interceptor and the authenticator removed, so the device token is never sent to the
 * release host. Every hop, redirects included, must pass the APK URL allowlist.
 */
class UpdateFlow(
    private val context: Context,
    baseClient: OkHttpClient,
    private val installer: UpdateInstaller = UpdateInstaller(context),
) {
    private val client: OkHttpClient = baseClient.newBuilder()
        .apply {
            interceptors().clear()
            networkInterceptors().clear()
        }
        .authenticator(Authenticator.NONE)
        .addNetworkInterceptor { chain ->
            val url = chain.request().url.toString()
            if (!UpdateVerifier.isAllowedApkUrl(url)) throw IOException("update download left the allowlist: $url")
            chain.proceed(chain.request())
        }
        .build()

    /** [onProgress] gets a fraction while downloading, then null once verification starts. */
    suspend fun downloadVerifyInstall(manifest: UpdateManifest, onProgress: (Float?) -> Unit): UpdateProgress =
        withContext(Dispatchers.IO) {
            val url = manifest.apkUrl
            if (url == null || !manifest.isInstallable()) return@withContext UpdateProgress.Failed(R.string.update_manual_only)
            val apk = File(File(context.cacheDir, "updates").apply { mkdirs() }, "fastshare-update.apk")
            try {
                val sha = client.newCall(Request.Builder().url(url).build()).execute().use { response ->
                    if (!response.isSuccessful) throw IOException("update download failed: HTTP ${response.code}")
                    val body = response.body ?: throw IOException("update download returned no body")
                    val total = body.contentLength()
                    val counted = CountingInputStream(body.byteStream()) { read ->
                        if (total > 0) onProgress((read.toFloat() / total).coerceIn(0f, 1f))
                    }
                    UpdateDownloader.streamToFile(counted, apk)
                }
                onProgress(null)
                installer.verify(apk, sha, manifest)
                installer.install(apk, statusIntent().intentSender)
                UpdateProgress.AwaitingInstall
            } catch (e: CancellationException) {
                apk.delete()
                throw e
            } catch (e: UpdateRejectedException) {
                UpdateProgress.Failed(R.string.update_failed_rejected)
            } catch (e: IOException) {
                apk.delete()
                UpdateProgress.Failed(R.string.update_failed_download)
            }
        }

    private fun statusIntent(): PendingIntent {
        val intent = Intent(context, InstallStatusReceiver::class.java).setPackage(context.packageName)
        // The installer fills in the status extras, so the intent must be mutable on API 31+.
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
    }
}

private class CountingInputStream(input: InputStream, private val onRead: (Long) -> Unit) : FilterInputStream(input) {
    private var count = 0L

    override fun read(): Int = super.read().also { if (it >= 0) report(1) }

    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) report(it.toLong()) }

    private fun report(n: Long) {
        count += n
        onRead(count)
    }
}
