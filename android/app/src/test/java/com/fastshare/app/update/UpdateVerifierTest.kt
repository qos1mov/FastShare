package com.fastshare.app.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateVerifierTest {
    private val hash = "a".repeat(64)
    private val cert = "b".repeat(64)
    private val pkg = "com.fastshare.app"

    private fun verify(
        expected: String? = hash,
        actual: String = hash,
        archivePkg: String? = pkg,
        archiveVersion: Long = 2,
        archiveCerts: Set<String> = setOf(cert),
        installedCerts: Set<String> = setOf(cert),
        manifestCert: String? = cert
    ) = UpdateVerifier.verifyArchive(expected, actual, pkg, archivePkg, 1, archiveVersion, installedCerts, archiveCerts, manifestCert)

    private fun manifest(latest: Long = 2, min: Long = 1, mandatory: Boolean = false) =
        UpdateManifest(latest, "x", min, mandatory, null, null, null)

    @Test fun validMatchIsAccepted() = assertEquals(VerifyResult.Accepted, verify())

    @Test fun colonSeparatedUppercaseCertMatches() =
        assertEquals(VerifyResult.Accepted, verify(manifestCert = cert.uppercase().chunked(2).joinToString(":")))

    @Test fun wrongHashRejected() = assertEquals(VerifyResult.Rejected(RejectReason.HASH_MISMATCH), verify(actual = "c".repeat(64)))

    @Test fun missingOrMalformedExpectedHashRejected() {
        assertEquals(VerifyResult.Rejected(RejectReason.INVALID_EXPECTED_HASH), verify(expected = null))
        assertEquals(VerifyResult.Rejected(RejectReason.INVALID_EXPECTED_HASH), verify(expected = "abc"))
    }

    @Test fun wrongPackageRejected() {
        assertEquals(VerifyResult.Rejected(RejectReason.WRONG_PACKAGE), verify(archivePkg = "com.evil.app"))
        assertEquals(VerifyResult.Rejected(RejectReason.WRONG_PACKAGE), verify(archivePkg = null))
    }

    @Test fun sameOrOlderVersionRejected() {
        assertEquals(VerifyResult.Rejected(RejectReason.NOT_NEWER), verify(archiveVersion = 1))
        assertEquals(VerifyResult.Rejected(RejectReason.NOT_NEWER), verify(archiveVersion = 0))
    }

    @Test fun wrongCertRejected() = assertEquals(
        VerifyResult.Rejected(RejectReason.CERT_MISMATCH),
        verify(archiveCerts = setOf("d".repeat(64)))
    )

    @Test fun extraSignerRejected() =
        assertEquals(VerifyResult.Rejected(RejectReason.CERT_MISMATCH), verify(archiveCerts = setOf(cert, "d".repeat(64))))

    @Test fun unsignedArchiveRejected() = assertEquals(VerifyResult.Rejected(RejectReason.NO_SIGNATURES), verify(archiveCerts = emptySet()))

    @Test fun manifestCertDisagreeingRejected() =
        assertEquals(VerifyResult.Rejected(RejectReason.MANIFEST_CERT_MISMATCH), verify(manifestCert = "e".repeat(64)))

    @Test fun allowlistedReleaseUrlAccepted() {
        assertTrue(UpdateVerifier.isAllowedApkUrl("https://github.com/qos1mov/FastShare/releases/download/v1.0.0/app.apk"))
        assertTrue(UpdateVerifier.isAllowedApkUrl("https://objects.githubusercontent.com/x/y.apk"))
    }

    @Test fun nonAllowlistedHostsRejected() {
        listOf(
            null,
            "",
            "http://github.com/qos1mov/FastShare/releases/download/v1/app.apk",
            "https://evil.com/qos1mov/FastShare/releases/app.apk",
            "https://github.com@evil.com/qos1mov/FastShare/releases/app.apk",
            "https://github.com.evil.com/qos1mov/FastShare/releases/app.apk",
            "https://github.com/other/repo/releases/download/v1/app.apk",
            "https://github.com/qos1mov/FastShare/releases/../../evil/app.apk",
            "https://github.com:8443/qos1mov/FastShare/releases/app.apk",
            "not a url"
        ).forEach { assertFalse("accepted $it", UpdateVerifier.isAllowedApkUrl(it)) }
    }

    private val own = "https://phones.example.test:8443/"

    @Test fun githubReleaseAssetsHostAccepted() =
        assertTrue(UpdateVerifier.isAllowedApkUrl("https://release-assets.githubusercontent.com/github-production-release-asset/1/x?sp=r"))

    @Test fun ownApkRouteAccepted() =
        assertTrue(UpdateVerifier.isAllowedApkUrl("https://phones.example.test:8443/api/v1/app/apk", ownBaseUrl = own))

    @Test fun ownHostOtherwiseRejected() {
        listOf(
            "https://phones.example.test:8443/api/v1/devices",
            "https://phones.example.test/api/v1/app/apk",
            "https://phones.example.test:9443/api/v1/app/apk",
            "http://phones.example.test:8443/api/v1/app/apk",
            "https://u@phones.example.test:8443/api/v1/app/apk",
            "https://phones.example.test:8443/api/v1/app/apk?x=1",
            "https://evil.test:8443/api/v1/app/apk",
            "https://phones.example.test:8443/api/v1/app/../app/apk"
        ).forEach { assertFalse("accepted $it", UpdateVerifier.isAllowedApkUrl(it, ownBaseUrl = own)) }
        assertFalse(UpdateVerifier.isAllowedApkUrl("http://127.0.0.1:8000/api/v1/app/apk", ownBaseUrl = "http://127.0.0.1:8000/"))
    }

    @Test fun decisions() {
        assertEquals(UpdateDecision.REQUIRED, UpdateVerifier.decide(1, manifest(latest = 3, min = 2)))
        assertEquals(UpdateDecision.REQUIRED, UpdateVerifier.decide(1, manifest(mandatory = true)))
        assertEquals(UpdateDecision.OPTIONAL, UpdateVerifier.decide(1, manifest()))
        assertEquals(UpdateDecision.UP_TO_DATE, UpdateVerifier.decide(2, manifest()))
        assertEquals(UpdateDecision.UP_TO_DATE, UpdateVerifier.decide(5, manifest(mandatory = true)))
    }
}
