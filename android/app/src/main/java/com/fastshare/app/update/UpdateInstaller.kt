package com.fastshare.app.update

import android.content.Context
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import java.io.File
import java.io.InputStream
import java.security.MessageDigest

/** Facts read from an APK file and from the installed app, for [UpdateVerifier] to judge. */
data class ArchiveFacts(
    val sha256: String,
    val packageName: String?,
    val versionCode: Long,
    val certDigests: Set<String>,
)

/** Reads signing certificate digests and identity without installing anything. */
interface PackageFacts {
    fun installedPackageName(): String
    fun installedVersionCode(): Long
    fun installedCertDigests(): Set<String>
    fun archiveFacts(apk: File, sha256: String): ArchiveFacts
}

class AndroidPackageFacts(private val context: Context) : PackageFacts {
    private val pm: PackageManager get() = context.packageManager

    override fun installedPackageName(): String = context.packageName

    @Suppress("DEPRECATION")
    override fun installedVersionCode(): Long {
        val info = pm.getPackageInfo(context.packageName, signingFlags())
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
    }

    override fun installedCertDigests(): Set<String> =
        digestsOf(pm.getPackageInfo(context.packageName, signingFlags()))

    @Suppress("DEPRECATION")
    override fun archiveFacts(apk: File, sha256: String): ArchiveFacts {
        val info = pm.getPackageArchiveInfo(apk.absolutePath, signingFlags())
            ?: return ArchiveFacts(sha256, null, 0L, emptySet())
        val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
        return ArchiveFacts(sha256, info.packageName, code, digestsOf(info))
    }

    @Suppress("DEPRECATION")
    private fun signingFlags(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) PackageManager.GET_SIGNING_CERTIFICATES
        else PackageManager.GET_SIGNATURES

    @Suppress("DEPRECATION")
    private fun digestsOf(info: android.content.pm.PackageInfo): Set<String> {
        val signatures = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.signingInfo?.apkContentsSigners ?: emptyArray()
        } else {
            info.signatures ?: emptyArray()
        }
        return signatures.mapNotNull { it?.toByteArray() }
            .map { bytes -> UpdateDownloader.hex(MessageDigest.getInstance("SHA-256").digest(bytes)) }
            .toSet()
    }
}

/** Streams an update APK to a cache file while hashing it; never holds the APK in memory. */
object UpdateDownloader {
    const val BUFFER_BYTES = 64 * 1024

    fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    /** Copies [input] into [target] and returns the SHA-256 of what was written. */
    fun streamToFile(input: InputStream, target: File, isCancelled: () -> Boolean = { false }): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_BYTES)
        target.outputStream().use { out ->
            input.use { source ->
                while (true) {
                    if (isCancelled()) {
                        target.delete()
                        throw UpdateCancelledException()
                    }
                    val n = source.read(buffer)
                    if (n < 0) break
                    digest.update(buffer, 0, n)
                    out.write(buffer, 0, n)
                }
            }
        }
        return hex(digest.digest())
    }
}

class UpdateCancelledException : Exception("update download cancelled")

class UpdateRejectedException(val reason: RejectReason) : Exception("update rejected: $reason")

/**
 * Pure verification step: no Android Context, so it is unit-tested directly.
 * A rejected APK is deleted and never offered for installation.
 */
object UpdateVerification {
    fun verify(facts: PackageFacts, apk: File, actualSha256: String, manifest: UpdateManifest): ArchiveFacts {
        val archive = facts.archiveFacts(apk, actualSha256)
        val result = UpdateVerifier.verifyArchive(
            expectedSha256 = manifest.apkSha256,
            actualSha256 = actualSha256,
            installedPackage = facts.installedPackageName(),
            archivePackage = archive.packageName,
            installedVersionCode = facts.installedVersionCode(),
            archiveVersionCode = archive.versionCode,
            installedCertDigests = facts.installedCertDigests(),
            archiveCertDigests = archive.certDigests,
            manifestCertSha256 = manifest.signingCertSha256,
        )
        if (result is VerifyResult.Rejected) {
            apk.delete()
            throw UpdateRejectedException(result.reason)
        }
        return archive
    }
}

/**
 * Verifies a downloaded APK and hands it to the system installer.
 *
 * The install itself always goes through a [PackageInstaller] session that the user
 * confirms; there is no silent install path.
 */
class UpdateInstaller(
    private val context: Context,
    private val facts: PackageFacts = AndroidPackageFacts(context),
) {
    /** Throws [UpdateRejectedException] when the APK does not match the installed app. */
    fun verify(apk: File, actualSha256: String, manifest: UpdateManifest): ArchiveFacts =
        UpdateVerification.verify(facts, apk, actualSha256, manifest)

    /** Opens a user-confirmed install session for an already verified APK. */
    fun install(apk: File, statusReceiver: android.content.IntentSender) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(context.packageName)
        val sessionId = installer.createSession(params)
        installer.openSession(sessionId).use { session ->
            session.openWrite("fastshare-update", 0, apk.length()).use { out ->
                apk.inputStream().use { input -> input.copyTo(out, UpdateDownloader.BUFFER_BYTES) }
                session.fsync(out)
            }
            session.commit(statusReceiver)
        }
    }
}
