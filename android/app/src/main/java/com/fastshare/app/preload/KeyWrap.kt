package com.fastshare.app.preload

import com.google.crypto.tink.HybridDecrypt
import com.google.crypto.tink.HybridEncrypt
import com.google.crypto.tink.KeyTemplate
import com.google.crypto.tink.KeysetHandle
import com.google.crypto.tink.RegistryConfiguration
import com.google.crypto.tink.TinkProtoKeysetFormat
import com.google.crypto.tink.hybrid.HpkeParameters
import com.google.crypto.tink.hybrid.HybridConfig
import java.util.Base64

/**
 * Wraps a preload content key for exactly one receiver with HPKE
 * (DHKEM X25519, HKDF-SHA256, AES-256-GCM) from Google Tink.
 *
 * The context binds the preload id and the receiver device id, so a wrapped key cannot be
 * replayed for another preload or handed to another device. Key pairs are generated on the
 * device; only the public keyset ever leaves it.
 */
object KeyWrap {
    init {
        HybridConfig.register()
    }

    private val parameters: HpkeParameters =
        HpkeParameters
            .builder()
            .setVariant(HpkeParameters.Variant.NO_PREFIX)
            .setKemId(HpkeParameters.KemId.DHKEM_X25519_HKDF_SHA256)
            .setKdfId(HpkeParameters.KdfId.HKDF_SHA256)
            .setAeadId(HpkeParameters.AeadId.AES_256_GCM)
            .build()

    /** Template for a stored keyset (AndroidKeysetManager) with the same HPKE parameters. */
    fun keyTemplate(): KeyTemplate = KeyTemplate.createFrom(parameters)

    /** Base64url WITHOUT padding: the server's public_key pattern rejects '='. */
    fun encodePublicKey(publicKey: ByteArray): String = Base64.getUrlEncoder().withoutPadding().encodeToString(publicKey)

    /** A new private keyset; it never leaves the device that generated it. */
    fun newKeyPair(): KeysetHandle = KeysetHandle.generateNew(parameters, RegistryConfiguration.get())

    /** The public half, serialized without any secret, as published to the server. */
    fun publicKey(privateKeyset: KeysetHandle): ByteArray = TinkProtoKeysetFormat.serializeKeysetWithoutSecret(
        privateKeyset.publicKeysetHandle,
        RegistryConfiguration.get()
    )

    fun context(preloadId: String, receiverDeviceId: String): ByteArray =
        "fastshare-preload-v1|$preloadId|$receiverDeviceId".toByteArray(Charsets.UTF_8)

    fun wrap(contentKey: ByteArray, receiverPublicKey: ByteArray, context: ByteArray): ByteArray {
        require(contentKey.size == ContentCipher.KEY_BYTES) { "content key must be 32 bytes" }
        val handle = TinkProtoKeysetFormat.parseKeysetWithoutSecret(receiverPublicKey, RegistryConfiguration.get())
        return handle
            .getPrimitive(RegistryConfiguration.get(), HybridEncrypt::class.java)
            .encrypt(contentKey, context)
    }

    /** Seals a [KeyBundle] (key plus plaintext hashes) for one receiver. */
    fun wrapBundle(bundle: KeyBundle, receiverPublicKey: ByteArray, context: ByteArray): ByteArray {
        val handle = TinkProtoKeysetFormat.parseKeysetWithoutSecret(receiverPublicKey, RegistryConfiguration.get())
        return handle
            .getPrimitive(RegistryConfiguration.get(), HybridEncrypt::class.java)
            .encrypt(bundle.encode(), context)
    }

    /** Opens a bundle sealed by [wrapBundle]; throws for another receiver, context or a bad length. */
    fun unwrapBundle(wrapped: ByteArray, privateKeyset: KeysetHandle, context: ByteArray): KeyBundle =
        KeyBundle.decode(unwrap(wrapped, privateKeyset, context))

    /** Throws [java.security.GeneralSecurityException] for another receiver's key or context. */
    fun unwrap(wrapped: ByteArray, privateKeyset: KeysetHandle, context: ByteArray): ByteArray = privateKeyset
        .getPrimitive(RegistryConfiguration.get(), HybridDecrypt::class.java)
        .decrypt(wrapped, context)
}
