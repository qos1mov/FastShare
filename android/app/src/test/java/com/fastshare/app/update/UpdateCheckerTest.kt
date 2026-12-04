package com.fastshare.app.update

import com.fastshare.app.network.AppVersionInfo
import com.fastshare.app.network.FastShareApi
import java.io.IOException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private const val GOOD_URL = "https://github.com/qos1mov/FastShare/releases/download/v1/app.apk"

private class FakeVersionApi(private val info: AppVersionInfo? = null, private val error: Exception? = null) :
    FastShareApi by UnsupportedApi {
    override suspend fun appVersion(): AppVersionInfo {
        error?.let { throw it }
        return info!!
    }
}

private fun info(latest: Int = 2, min: Int = 1, mandatory: Boolean = false, url: String? = GOOD_URL, sha: String? = "a".repeat(64)) =
    AppVersionInfo(
        latestVersionCode = latest,
        latestVersionName = "1.0.0",
        minSupportedVersionCode = min,
        mandatory = mandatory,
        notes = "",
        apkUrl = url,
        apkSha256 = sha,
        signingCertSha256 = "b".repeat(64)
    )

class UpdateCheckerTest {
    @Test
    fun upToDateWhenInstalledIsLatest() = runBlocking {
        val status = UpdateChecker(FakeVersionApi(info()), installedVersionCode = 2).check()
        assertEquals(UpdateStatus.UpToDate, status)
    }

    @Test
    fun optionalUpdateIsInstallableWithAllowlistedUrl() = runBlocking {
        val status = UpdateChecker(FakeVersionApi(info()), installedVersionCode = 1).check()
        val available = status as UpdateStatus.Available
        assertEquals(false, available.required)
        assertTrue(available.installable)
    }

    @Test
    fun mandatoryFlagMakesUpdateRequired() = runBlocking {
        val status = UpdateChecker(FakeVersionApi(info(mandatory = true)), installedVersionCode = 1).check()
        assertTrue((status as UpdateStatus.Available).required)
    }

    @Test
    fun belowMinSupportedMakesUpdateRequired() = runBlocking {
        val status = UpdateChecker(FakeVersionApi(info(latest = 5, min = 4)), installedVersionCode = 3).check()
        assertTrue((status as UpdateStatus.Available).required)
    }

    @Test
    fun nonAllowlistedUrlIsNotInstallable() = runBlocking {
        val status = UpdateChecker(FakeVersionApi(info(url = "https://evil.com/app.apk")), installedVersionCode = 1).check()
        assertEquals(false, (status as UpdateStatus.Available).installable)
    }

    @Test
    fun missingHashIsNotInstallable() = runBlocking {
        val status = UpdateChecker(FakeVersionApi(info(sha = null)), installedVersionCode = 1).check()
        assertEquals(false, (status as UpdateStatus.Available).installable)
    }

    @Test
    fun missingUrlIsNotInstallable() = runBlocking {
        val status = UpdateChecker(FakeVersionApi(info(url = null)), installedVersionCode = 1).check()
        assertEquals(false, (status as UpdateStatus.Available).installable)
    }

    @Test
    fun serverErrorIsReportedAsUnreachable() = runBlocking {
        val status = UpdateChecker(FakeVersionApi(error = IOException("offline")), installedVersionCode = 1).check()
        assertTrue(status is UpdateStatus.Unreachable)
    }
}
