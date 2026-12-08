package com.fastshare.app.lan

import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.util.Date
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * An Android Keystore key is opaque: getEncoded() is null. These tests stand in for it with a key
 * that refuses to be exported, so the identity is proven not to depend on key material it cannot read.
 */
class LanKeyManagerTest {
    private class OpaqueKey(private val real: PrivateKey) : PrivateKey {
        override fun getAlgorithm(): String = real.algorithm

        override fun getFormat(): String? = null

        override fun getEncoded(): ByteArray? = null
    }

    private fun opaqueIdentity(): LanIdentity {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(256) }.generateKeyPair()
        val name = X500Name("CN=FastShare LAN")
        val now = System.currentTimeMillis()
        val holder = JcaX509v3CertificateBuilder(name, BigInteger.valueOf(now), Date(now), Date(now + DAY_MS), name, pair.public)
            .build(JcaContentSignerBuilder("SHA256withECDSA").build(pair.private))
        return LanIdentity(OpaqueKey(pair.private), JcaX509CertificateConverter().getCertificate(holder))
    }

    /** Why the PKCS12 copy had to go: an opaque key cannot be put into a key store. */
    @Test fun anOpaqueKeyCannotBeCopiedIntoPkcs12() {
        val id = opaqueIdentity()
        val store = KeyStore.getInstance("PKCS12").apply { load(null, null) }
        assertThrows(Exception::class.java) {
            store.setKeyEntry("k", id.privateKey, CharArray(0), arrayOf(id.certificate))
        }
    }

    @Test fun theContextIsBuiltWithAnOpaqueKeyAndHandsOverTheKeyItself() {
        val id = opaqueIdentity()
        id.sslContext(PinnedTrustManager.exactly(id.pin))
        val km = id.keyManager
        val alias = km.chooseServerAlias("EC", null, null)
        assertSame(id.privateKey, km.getPrivateKey(alias))
        assertArrayEquals(arrayOf(id.certificate), km.getCertificateChain(alias))
        assertSame(id.privateKey, km.getPrivateKey(km.chooseClientAlias(arrayOf("EC_EC"), null, null)))
    }

    @Test fun anotherKeyTypeOrAliasGetsNothing() {
        val km = opaqueIdentity().keyManager
        assertNull(km.chooseServerAlias("RSA", null, null))
        assertNull(km.chooseClientAlias(arrayOf("RSA"), null, null))
        assertNull(km.getPrivateKey("other"))
        assertNull(km.getCertificateChain("other"))
    }

    private companion object {
        const val DAY_MS = 24L * 60 * 60 * 1000
    }
}
