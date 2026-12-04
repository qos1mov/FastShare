package com.fastshare.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.security.MessageDigest

private class FakeFacts(
    private val installedPkg: String = "com.fastshare.app",
    private val installedCode: Long = 1,
    private val installedCerts: Set<String> = setOf("b".repeat(64)),
    private val archivePkg: String? = "com.fastshare.app",
    private val archiveCode: Long = 2,
    private val archiveCerts: Set<String> = setOf("b".repeat(64)),
) : PackageFacts {
    override fun installedPackageName() = installedPkg
    override fun installedVersionCode() = installedCode
    override fun installedCertDigests() = installedCerts
    override fun archiveFacts(apk: File, sha256: String) =
        ArchiveFacts(sha256, archivePkg, archiveCode, archiveCerts)
}

class UpdateDownloaderTest {
    @Test
    fun streamingHashMatchesContentAndWritesFile() {
        val data = ByteArray(200_000) { (it % 13).toByte() }
        val expected = UpdateDownloader.hex(MessageDigest.getInstance("SHA-256").digest(data))
        val target = File.createTempFile("fs-apk", ".apk")
        try {
            val actual = UpdateDownloader.streamToFile(ByteArrayInputStream(data), target)
            assertEquals(expected, actual)
            assertEquals(data.size.toLong(), target.length())
        } finally {
            target.delete()
        }
    }

    @Test
    fun cancellationDeletesPartialFile() {
        val target = File.createTempFile("fs-apk", ".apk")
        try {
            var calls = 0
            val e = runCatching {
                UpdateDownloader.streamToFile(
                    ByteArrayInputStream(ByteArray(500_000)),
                    target,
                    isCancelled = { calls++ > 0 },
                )
            }.exceptionOrNull()
            assertTrue(e is UpdateCancelledException)
            assertFalse(target.exists())
        } finally {
            target.delete()
        }
    }
}

class UpdateVerificationTest {
    private val sha = "a".repeat(64)

    private fun manifest(hash: String? = "a".repeat(64), cert: String? = "b".repeat(64)) =
        UpdateManifest(
            latestVersionCode = 2,
            latestVersionName = "1.0.0",
            minSupportedVersionCode = 1,
            mandatory = false,
            apkUrl = "https://github.com/qos1mov/FastShare/releases/download/v1/app.apk",
            apkSha256 = hash,
            signingCertSha256 = cert,
        )

    private fun tempApk(): File = File.createTempFile("fs-verify", ".apk").apply { writeBytes(ByteArray(16)) }

    private fun reasonOf(facts: PackageFacts, apk: File, actual: String, m: UpdateManifest): RejectReason {
        val e = runCatching { UpdateVerification.verify(facts, apk, actual, m) }.exceptionOrNull()
        return (e as UpdateRejectedException).reason
    }

    @Test
    fun validArchiveIsAcceptedAndKept() {
        val apk = tempApk()
        try {
            val archive = UpdateVerification.verify(FakeFacts(), apk, sha, manifest())
            assertEquals("com.fastshare.app", archive.packageName)
            assertTrue(apk.exists())
        } finally {
            apk.delete()
        }
    }

    @Test
    fun wrongHashIsRejectedAndFileDeleted() {
        val apk = tempApk()
        try {
            assertEquals(RejectReason.HASH_MISMATCH, reasonOf(FakeFacts(), apk, "c".repeat(64), manifest()))
            assertFalse(apk.exists())
        } finally {
            apk.delete()
        }
    }

    @Test
    fun wrongSigningCertIsRejectedAndFileDeleted() {
        val apk = tempApk()
        try {
            val facts = FakeFacts(archiveCerts = setOf("d".repeat(64)))
            assertEquals(RejectReason.CERT_MISMATCH, reasonOf(facts, apk, sha, manifest()))
            assertFalse(apk.exists())
        } finally {
            apk.delete()
        }
    }

    @Test
    fun wrongPackageIsRejectedAndFileDeleted() {
        val apk = tempApk()
        try {
            val facts = FakeFacts(archivePkg = "com.evil.app")
            assertEquals(RejectReason.WRONG_PACKAGE, reasonOf(facts, apk, sha, manifest()))
            assertFalse(apk.exists())
        } finally {
            apk.delete()
        }
    }

    @Test
    fun unsignedArchiveIsRejected() {
        val apk = tempApk()
        try {
            val facts = FakeFacts(archiveCerts = emptySet())
            assertEquals(RejectReason.NO_SIGNATURES, reasonOf(facts, apk, sha, manifest()))
        } finally {
            apk.delete()
        }
    }

    @Test
    fun olderArchiveIsRejected() {
        val apk = tempApk()
        try {
            assertEquals(RejectReason.NOT_NEWER, reasonOf(FakeFacts(archiveCode = 1), apk, sha, manifest()))
        } finally {
            apk.delete()
        }
    }

    @Test
    fun manifestWithoutHashIsRejected() {
        val apk = tempApk()
        try {
            assertEquals(
                RejectReason.INVALID_EXPECTED_HASH,
                reasonOf(FakeFacts(), apk, sha, manifest(hash = null)),
            )
        } finally {
            apk.delete()
        }
    }

    @Test
    fun manifestCertDisagreeingWithArchiveIsRejected() {
        val apk = tempApk()
        try {
            assertEquals(
                RejectReason.MANIFEST_CERT_MISMATCH,
                reasonOf(FakeFacts(), apk, sha, manifest(cert = "e".repeat(64))),
            )
        } finally {
            apk.delete()
        }
    }
}
