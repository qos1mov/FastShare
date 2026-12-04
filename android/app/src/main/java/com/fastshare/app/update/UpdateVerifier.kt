package com.fastshare.app.update

import java.net.URI

/** Update metadata from GET /api/v1/app/version. */
data class UpdateManifest(
    val latestVersionCode: Long,
    val latestVersionName: String,
    val minSupportedVersionCode: Long,
    val mandatory: Boolean,
    val apkUrl: String?,
    val apkSha256: String?,
    val signingCertSha256: String?,
)

enum class UpdateDecision { UP_TO_DATE, OPTIONAL, REQUIRED }

enum class RejectReason {
    INVALID_EXPECTED_HASH,
    HASH_MISMATCH,
    WRONG_PACKAGE,
    NOT_NEWER,
    NO_SIGNATURES,
    CERT_MISMATCH,
    MANIFEST_CERT_MISMATCH,
}

sealed interface VerifyResult {
    data object Accepted : VerifyResult

    data class Rejected(val reason: RejectReason) : VerifyResult
}

/**
 * Pure decision logic for updates. Android code collects the facts (downloaded file hash,
 * getPackageArchiveInfo package name, versionCode and signing cert digests) and this object
 * decides. Nothing here installs anything; installation always goes through a
 * PackageInstaller session the user confirms.
 */
object UpdateVerifier {
    private val SHA256 = Regex("^[0-9a-f]{64}$")
    const val RELEASES_PATH = "/qos1mov/FastShare/releases/"
    val DEFAULT_ALLOWED_HOSTS = setOf("github.com", "objects.githubusercontent.com")

    fun decide(installedVersionCode: Long, manifest: UpdateManifest): UpdateDecision = when {
        installedVersionCode < manifest.minSupportedVersionCode -> UpdateDecision.REQUIRED
        manifest.latestVersionCode > installedVersionCode && manifest.mandatory -> UpdateDecision.REQUIRED
        manifest.latestVersionCode > installedVersionCode -> UpdateDecision.OPTIONAL
        else -> UpdateDecision.UP_TO_DATE
    }

    fun isAllowedApkUrl(url: String?, allowedHosts: Set<String> = DEFAULT_ALLOWED_HOSTS): Boolean {
        if (url.isNullOrBlank()) return false
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        if (uri.scheme != "https") return false
        if (uri.rawUserInfo != null) return false
        if (uri.port != -1 && uri.port != 443) return false
        val host = uri.host?.lowercase() ?: return false
        if (host !in allowedHosts) return false
        val path = uri.rawPath ?: return false
        if (path.contains("..") || path.contains("%2e", ignoreCase = true)) return false
        if (host == "github.com" && !path.startsWith(RELEASES_PATH)) return false
        return true
    }

    fun normalizeDigest(value: String): String = value.replace(":", "").lowercase()

    fun verifyArchive(
        expectedSha256: String?,
        actualSha256: String,
        installedPackage: String,
        archivePackage: String?,
        installedVersionCode: Long,
        archiveVersionCode: Long,
        installedCertDigests: Set<String>,
        archiveCertDigests: Set<String>,
        manifestCertSha256: String?,
    ): VerifyResult {
        val expected = expectedSha256?.lowercase()
        if (expected == null || !SHA256.matches(expected)) return VerifyResult.Rejected(RejectReason.INVALID_EXPECTED_HASH)
        if (actualSha256.lowercase() != expected) return VerifyResult.Rejected(RejectReason.HASH_MISMATCH)
        if (archivePackage == null || archivePackage != installedPackage) return VerifyResult.Rejected(RejectReason.WRONG_PACKAGE)
        if (archiveVersionCode <= installedVersionCode) return VerifyResult.Rejected(RejectReason.NOT_NEWER)
        val installed = installedCertDigests.map(::normalizeDigest).toSet()
        val archive = archiveCertDigests.map(::normalizeDigest).toSet()
        if (installed.isEmpty() || archive.isEmpty()) return VerifyResult.Rejected(RejectReason.NO_SIGNATURES)
        if (installed != archive) return VerifyResult.Rejected(RejectReason.CERT_MISMATCH)
        if (manifestCertSha256 != null && normalizeDigest(manifestCertSha256) !in archive) {
            return VerifyResult.Rejected(RejectReason.MANIFEST_CERT_MISMATCH)
        }
        return VerifyResult.Accepted
    }
}
