package com.fastshare.app.lan

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Date
import javax.security.auth.x500.X500Principal

/**
 * The LAN identity in the Android Keystore: an EC P-256 key pair whose self-signed certificate the
 * Keystore generates at creation time. The private key is hardware-backed where the device supports
 * it and cannot be exported, so a stolen backup cannot impersonate this device on the LAN.
 *
 * The certificate is created once and kept, because the backend pins the first pin it sees for a
 * device: regenerating it would lock this device out of the direct path (handled by [LanPublisher]).
 * Not unit-testable off a device (the provider only exists on Android); covered by [LanIdentity] tests
 * with an equivalent certificate built in the JVM.
 */
object AndroidLanIdentity {
    const val ALIAS = "fastshare_lan_tls"
    private const val KEYSTORE = "AndroidKeyStore"
    private const val VALIDITY_YEARS = 20

    fun loadOrCreate(context: Context): LanIdentity {
        val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        existing(store)?.let { return it }
        synchronized(this) {
            // Another thread may have created it while this one waited.
            val reloaded = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            existing(reloaded)?.let { return it }
            generate(context)
            val after = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            return existing(after) ?: throw IllegalStateException("LAN identity missing after creation")
        }
    }

    private fun existing(store: KeyStore): LanIdentity? {
        val key = store.getKey(ALIAS, null) as? PrivateKey ?: return null
        val cert = store.getCertificate(ALIAS) as? X509Certificate ?: return null
        return LanIdentity(key, cert)
    }

    private fun generate(context: Context) {
        val start = System.currentTimeMillis()
        val end = start + VALIDITY_YEARS * 365L * 24 * 60 * 60 * 1000
        val builder = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
            .setAlgorithmParameterSpec(java.security.spec.ECGenParameterSpec("secp256r1"))
            // TLS signs a digest the provider computed already (NONEwithECDSA in Conscrypt), so NONE is allowed too.
            .setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256)
            // The subject carries no device name, no user data and no network address.
            .setCertificateSubject(X500Principal("CN=FastShare LAN"))
            .setCertificateSerialNumber(BigInteger.valueOf(start))
            .setCertificateNotBefore(Date(start))
            .setCertificateNotAfter(Date(end))
        // A screen-lock change must not invalidate the key: the LAN path has to work on a locked phone.
        builder.setUserAuthenticationRequired(false)
        val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, KEYSTORE)
        generator.initialize(builder.build())
        generator.generateKeyPair()
        // context is unused beyond making the call site explicit about app scope; the keystore is per-app.
        check(context.applicationContext != null)
    }
}
