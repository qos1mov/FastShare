package com.fastshare.app.update

import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory

/** GitHub "latest release" response, only the fields the updater reads. Kept by R8 (see proguard-rules.pro). */
data class GithubRelease(val tag_name: String? = null, val assets: List<GithubAsset>? = null)

data class GithubAsset(val name: String? = null, val browser_download_url: String? = null)

/** A release the updater can install: the APK, its checksum file, and the version code derived from the tag. */
data class ReleaseInfo(
    val tag: String,
    val versionName: String,
    val versionCode: Long,
    val apkName: String,
    val apkUrl: String,
    val sha256Url: String
)

object Releases {
    /** CI publishes versionCode = 10000 + N for tag v0.1.N. */
    const val CODE_BASE = 10000L

    private val TAG = Regex("""^v?(\d+)\.(\d+)\.(\d+)$""")
    private val HEX64 = Regex("""^[0-9a-fA-F]{64}$""")
    private val adapter = Moshi.Builder().add(KotlinJsonAdapterFactory()).build().adapter(GithubRelease::class.java)

    /** "v0.1.157" -> 10157, or null when the tag is not a FastShare release tag. */
    fun versionCodeOf(tag: String): Long? {
        val patch = TAG.matchEntire(tag.trim())?.groupValues?.get(3)?.toLongOrNull() ?: return null
        return CODE_BASE + patch
    }

    fun versionNameOf(tag: String): String = tag.trim().removePrefix("v")

    fun isNewer(latestCode: Long, installedCode: Long): Boolean = latestCode > installedCode

    /** Only GitHub hosts over HTTPS may serve the update. */
    fun isAllowedUrl(url: String): Boolean {
        val m = Regex("""^https://([^/:?#]+)(/|$|\?|#|:443)""").find(url) ?: return false
        val host = m.groupValues[1].lowercase()
        return host == "github.com" || host == "api.github.com" || host.endsWith(".githubusercontent.com")
    }

    /** Parses the API body; null when it is malformed or has no usable APK and checksum assets. */
    fun parse(json: String): ReleaseInfo? {
        val release = try {
            adapter.fromJson(json)
        } catch (e: java.io.IOException) {
            null
        } catch (e: com.squareup.moshi.JsonDataException) {
            null
        } ?: return null
        val tag = release.tag_name ?: return null
        val code = versionCodeOf(tag) ?: return null
        val name = versionNameOf(tag)
        val apkName = "FastShare-$name.apk"
        val assets = release.assets.orEmpty()
        val apk = assets.firstOrNull { it.name == apkName }?.browser_download_url
        val sha = assets.firstOrNull { it.name == "$apkName.sha256" }?.browser_download_url
        if (apk == null || sha == null || !isAllowedUrl(apk) || !isAllowedUrl(sha)) return null
        return ReleaseInfo(tag, name, code, apkName, apk, sha)
    }

    /** Reads `<hex>  <filename>`; returns the lowercase hex, or null when the text is not a SHA-256 line. */
    fun parseSha256(text: String): String? {
        val token = text.trim().lineSequence().firstOrNull()?.trim()?.split(Regex("\\s+"))?.firstOrNull() ?: return null
        return if (HEX64.matches(token)) token.lowercase() else null
    }
}

/** At most one check per [INTERVAL_MS]. */
object UpdateSchedule {
    const val INTERVAL_MS = 6L * 60 * 60 * 1000

    fun due(lastCheckedMs: Long, nowMs: Long): Boolean =
        lastCheckedMs <= 0L || nowMs < lastCheckedMs || nowMs - lastCheckedMs >= INTERVAL_MS
}

sealed interface UpdateStatus {
    data object UpToDate : UpdateStatus

    data class Available(val release: ReleaseInfo) : UpdateStatus

    data object Unreachable : UpdateStatus
}

/** Source of the latest-release JSON; the real one uses HTTPS, tests use a fake. */
fun interface ReleaseSource {
    fun fetchLatestJson(): String
}

class UpdateChecker(private val source: ReleaseSource, private val installedVersionCode: Long) {
    fun check(): UpdateStatus {
        val body = try {
            source.fetchLatestJson()
        } catch (e: java.io.IOException) {
            return UpdateStatus.Unreachable
        }
        val release = Releases.parse(body) ?: return UpdateStatus.Unreachable
        return if (Releases.isNewer(release.versionCode, installedVersionCode)) UpdateStatus.Available(release) else UpdateStatus.UpToDate
    }
}

enum class RejectReason { HASH_MISMATCH, WRONG_PACKAGE, NOT_NEWER, SIGNER_MISMATCH }

/** Pure verification of a downloaded APK against the checksum file and the installed app. */
object UpdateVerification {
    fun reject(
        expectedSha256: String,
        actualSha256: String,
        installedPackage: String,
        archivePackage: String?,
        installedVersionCode: Long,
        archiveVersionCode: Long,
        installedCerts: Set<String>,
        archiveCerts: Set<String>
    ): RejectReason? = when {
        !expectedSha256.equals(actualSha256, ignoreCase = true) -> RejectReason.HASH_MISMATCH
        archivePackage != installedPackage -> RejectReason.WRONG_PACKAGE
        archiveVersionCode <= installedVersionCode -> RejectReason.NOT_NEWER
        installedCerts.isEmpty() || archiveCerts != installedCerts -> RejectReason.SIGNER_MISMATCH
        else -> null
    }
}
