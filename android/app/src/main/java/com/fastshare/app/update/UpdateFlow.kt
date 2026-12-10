package com.fastshare.app.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** The real [ReleaseSource]: the public GitHub API, no token. */
class GithubReleaseSource : ReleaseSource {
    override fun fetchLatestJson(): String = Http.getText(LATEST_URL, "application/vnd.github+json", MAX_JSON_BYTES)

    companion object {
        const val LATEST_URL = "https://api.github.com/repos/qos1mov/FastShare/releases/latest"
        private const val MAX_JSON_BYTES = 1 shl 20
    }
}

internal object Http {
    private const val TIMEOUT_MS = 15_000

    private fun open(url: String, accept: String): HttpURLConnection {
        require(Releases.isAllowedUrl(url)) { "blocked url" }
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = TIMEOUT_MS
        c.readTimeout = TIMEOUT_MS
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "FastShare-Updater")
        c.setRequestProperty("Accept", accept)
        return c
    }

    fun getText(url: String, accept: String, maxBytes: Int): String {
        val c = open(url, accept)
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val bytes = c.inputStream.use { it.readNBytesCapped(maxBytes) }
            return String(bytes, Charsets.UTF_8)
        } finally {
            c.disconnect()
        }
    }

    /** Streams the body to [target] while hashing; returns the SHA-256 hex. */
    fun download(url: String, target: File, onProgress: (Float?) -> Unit): String {
        val c = open(url, "application/octet-stream")
        try {
            if (c.responseCode != 200) throw IOException("HTTP ${c.responseCode}")
            val total = c.contentLengthLong
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            var read = 0L
            c.inputStream.use { input ->
                target.outputStream().use { out ->
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        digest.update(buffer, 0, n)
                        out.write(buffer, 0, n)
                        read += n
                        if (total > 0) onProgress((read.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        } finally {
            c.disconnect()
        }
    }
}

private fun java.io.InputStream.readNBytesCapped(max: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buf = ByteArray(8192)
    while (true) {
        val n = read(buf)
        if (n < 0) break
        out.write(buf, 0, n)
        if (out.size() > max) throw IOException("response too large")
    }
    return out.toByteArray()
}

sealed interface UpdateResult {
    data object AwaitingInstall : UpdateResult

    data class Failed(val rejected: Boolean) : UpdateResult
}

/** Download, verify and hand the APK to the system installer (the user confirms). */
class UpdateFlow(private val context: Context) {
    private val prefs = context.getSharedPreferences("update", Context.MODE_PRIVATE)

    fun due(nowMs: Long): Boolean = UpdateSchedule.due(prefs.getLong(KEY_LAST, 0L), nowMs)

    fun markChecked(nowMs: Long) = prefs.edit().putLong(KEY_LAST, nowMs).apply()

    fun installedVersionCode(): Long = codeOf(context.packageManager.getPackageInfo(context.packageName, 0))

    fun check(): UpdateStatus = UpdateChecker(GithubReleaseSource(), installedVersionCode()).check()

    /** Blocking; call off the main thread. [onProgress] gets a fraction, then null while verifying. */
    fun downloadVerifyInstall(release: ReleaseInfo, onProgress: (Float?) -> Unit): UpdateResult {
        val apk = File(File(context.cacheDir, "updates").apply { mkdirs() }, "fastshare-update.apk")
        return try {
            val expected = Releases.parseSha256(Http.getText(release.sha256Url, "text/plain", 4096))
                ?: throw IOException("bad checksum file")
            val actual = Http.download(release.apkUrl, apk, onProgress)
            onProgress(null)
            val archive = archiveInfo(apk)
            val reason = UpdateVerification.reject(
                expectedSha256 = expected,
                actualSha256 = actual,
                installedPackage = context.packageName,
                archivePackage = archive?.packageName,
                installedVersionCode = installedVersionCode(),
                archiveVersionCode = archive?.let { codeOf(it) } ?: 0L,
                installedCerts = certs(context.packageManager.getPackageInfo(context.packageName, signingFlags())),
                archiveCerts = archive?.let { certs(it) }.orEmpty()
            )
            if (reason != null) {
                apk.delete()
                return UpdateResult.Failed(rejected = true)
            }
            install(apk)
            UpdateResult.AwaitingInstall
        } catch (e: IOException) {
            apk.delete()
            UpdateResult.Failed(rejected = false)
        } catch (e: PackageManager.NameNotFoundException) {
            apk.delete()
            UpdateResult.Failed(rejected = false)
        } catch (e: SecurityException) {
            apk.delete()
            UpdateResult.Failed(rejected = false)
        }
    }

    private fun archiveInfo(apk: File): PackageInfo? = context.packageManager.getPackageArchiveInfo(apk.absolutePath, signingFlags())

    private fun install(apk: File) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        val id = installer.createSession(params)
        installer.openSession(id).use { session ->
            session.openWrite("fastshare-update", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out, 64 * 1024) }
                session.fsync(out)
            }
            session.commit(statusIntent().intentSender)
        }
    }

    private fun statusIntent(): PendingIntent {
        val intent = Intent(context, InstallStatusReceiver::class.java).setPackage(context.packageName)
        // The installer fills in status extras, so the intent must be mutable on API 31+.
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
    }

    @Suppress("DEPRECATION")
    private fun signingFlags(): Int = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        PackageManager.GET_SIGNING_CERTIFICATES
    } else {
        PackageManager.GET_SIGNATURES
    }

    @Suppress("DEPRECATION")
    private fun codeOf(info: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun certs(info: PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners ?: emptyArray()
        } else {
            info.signatures ?: emptyArray()
        }
        return signatures.map { s ->
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }
        }.toSet()
    }

    private companion object {
        const val KEY_LAST = "last_check_ms"
    }
}
