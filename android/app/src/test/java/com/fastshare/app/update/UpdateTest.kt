package com.fastshare.app.update

import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateTest {
    private val sha = "a".repeat(64)

    private fun json(tag: String = "v0.1.157", apk: String = "FastShare-0.1.157.apk") = """
        {"tag_name":"$tag","assets":[
          {"name":"FastShare.apk","browser_download_url":"https://github.com/qos1mov/FastShare/releases/download/$tag/FastShare.apk"},
          {"name":"$apk","browser_download_url":"https://github.com/qos1mov/FastShare/releases/download/$tag/$apk"},
          {"name":"$apk.sha256","browser_download_url":"https://github.com/qos1mov/FastShare/releases/download/$tag/$apk.sha256"}]}
    """.trimIndent()

    @Test fun versionCodeFromTag() {
        assertEquals(10157L, Releases.versionCodeOf("v0.1.157"))
        assertEquals(10001L, Releases.versionCodeOf("0.1.1"))
        assertNull(Releases.versionCodeOf("latest"))
        assertNull(Releases.versionCodeOf("v0.1"))
    }

    @Test fun newerLogic() {
        assertTrue(Releases.isNewer(10158, 10157))
        assertFalse(Releases.isNewer(10157, 10157))
        assertFalse(Releases.isNewer(10100, 10157))
    }

    @Test fun parsesSha() {
        assertEquals(sha, Releases.parseSha256("${sha.uppercase()}  FastShare-0.1.157.apk\n"))
        assertEquals(sha, Releases.parseSha256(sha))
        assertNull(Releases.parseSha256("nothex  file"))
        assertNull(Releases.parseSha256(""))
    }

    @Test fun parsesRelease() {
        val r = Releases.parse(json())!!
        assertEquals(10157L, r.versionCode)
        assertEquals("0.1.157", r.versionName)
        assertTrue(r.apkUrl.endsWith("FastShare-0.1.157.apk"))
        assertTrue(r.sha256Url.endsWith(".apk.sha256"))
    }

    @Test fun rejectsBadReleases() {
        assertNull(Releases.parse("not json"))
        assertNull(Releases.parse("""{"tag_name":"v0.1.5","assets":[]}"""))
        assertNull(Releases.parse(json(apk = "Other.apk")))
        assertNull(Releases.parse(json().replace("https://github.com", "http://evil.example")))
    }

    @Test fun urlAllowlist() {
        assertTrue(Releases.isAllowedUrl("https://github.com/a/b"))
        assertTrue(Releases.isAllowedUrl("https://objects.githubusercontent.com/x"))
        assertFalse(Releases.isAllowedUrl("https://github.com.evil.com/x"))
        assertFalse(Releases.isAllowedUrl("http://github.com/x"))
    }

    @Test fun schedule() {
        val h = 3_600_000L
        assertTrue(UpdateSchedule.due(0, 1000))
        assertFalse(UpdateSchedule.due(1000, 1000 + 5 * h))
        assertTrue(UpdateSchedule.due(1000, 1000 + 6 * h))
        assertTrue(UpdateSchedule.due(5000, 1000))
    }

    @Test fun checkerStatuses() {
        assertTrue(UpdateChecker({ json() }, 10100).check() is UpdateStatus.Available)
        assertEquals(UpdateStatus.UpToDate, UpdateChecker({ json() }, 10157).check())
        assertEquals(UpdateStatus.Unreachable, UpdateChecker({ throw IOException("offline") }, 10100).check())
        assertEquals(UpdateStatus.Unreachable, UpdateChecker({ "garbage" }, 10100).check())
    }

    private fun reject(
        expected: String = sha,
        actual: String = sha,
        pkg: String? = "p",
        archiveCode: Long = 2,
        archiveCerts: Set<String> = setOf("c")
    ) = UpdateVerification.reject(expected, actual, "p", pkg, 1, archiveCode, setOf("c"), archiveCerts)

    @Test fun verification() {
        assertNull(reject())
        assertEquals(RejectReason.HASH_MISMATCH, reject(actual = "b".repeat(64)))
        assertEquals(RejectReason.WRONG_PACKAGE, reject(pkg = "q"))
        assertEquals(RejectReason.NOT_NEWER, reject(archiveCode = 1))
        assertEquals(RejectReason.SIGNER_MISMATCH, reject(archiveCerts = setOf("d")))
        assertEquals(RejectReason.SIGNER_MISMATCH, reject(archiveCerts = emptySet()))
    }
}
