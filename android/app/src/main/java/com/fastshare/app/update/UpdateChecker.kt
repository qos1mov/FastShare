package com.fastshare.app.update

import com.fastshare.app.network.AppVersionInfo
import com.fastshare.app.network.FastShareApi
import kotlinx.coroutines.CancellationException

/** Result of one update check. */
sealed interface UpdateStatus {
    data object Unknown : UpdateStatus

    data object UpToDate : UpdateStatus

    data class Available(val manifest: UpdateManifest, val required: Boolean, val installable: Boolean) : UpdateStatus

    data class Unreachable(val error: Throwable) : UpdateStatus
}

/**
 * Asks the backend for update metadata and turns it into a decision.
 *
 * All judgement lives in [UpdateVerifier]; this class only fetches and maps. An APK URL
 * that is not on the allowlist makes the update non-installable, so the UI can tell the
 * user to update manually instead of downloading from an untrusted host.
 */
class UpdateChecker(
    private val api: FastShareApi,
    private val installedVersionCode: Long,
) {
    suspend fun check(): UpdateStatus {
        val info = try {
            api.appVersion()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return UpdateStatus.Unreachable(e)
        }
        val manifest = info.toManifest()
        return when (UpdateVerifier.decide(installedVersionCode, manifest)) {
            UpdateDecision.UP_TO_DATE -> UpdateStatus.UpToDate
            UpdateDecision.OPTIONAL -> UpdateStatus.Available(manifest, required = false, installable = manifest.isInstallable())
            UpdateDecision.REQUIRED -> UpdateStatus.Available(manifest, required = true, installable = manifest.isInstallable())
        }
    }
}

fun AppVersionInfo.toManifest(): UpdateManifest = UpdateManifest(
    latestVersionCode = latestVersionCode.toLong(),
    latestVersionName = latestVersionName,
    minSupportedVersionCode = minSupportedVersionCode.toLong(),
    mandatory = mandatory,
    apkUrl = apkUrl,
    apkSha256 = apkSha256,
    signingCertSha256 = signingCertSha256,
)

/** An update can only be downloaded in-app with an allowlisted URL and a declared hash. */
fun UpdateManifest.isInstallable(): Boolean =
    UpdateVerifier.isAllowedApkUrl(apkUrl) && !apkSha256.isNullOrBlank()
