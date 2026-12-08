package com.fastshare.app.preload

import java.security.GeneralSecurityException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class KeyBundleTest {
    private val bundle = KeyBundle(ByteArray(32) { 1 }, ByteArray(32) { 2 }, ByteArray(32) { 3 })

    @Test fun bundleRoundTripsThroughTheReceiverKeyOnly() {
        val mine = KeyWrap.newKeyPair()
        val other = KeyWrap.newKeyPair()
        val ctx = KeyWrap.context("p".repeat(32), "dev-b")
        val sealed = KeyWrap.wrapBundle(bundle, KeyWrap.publicKey(mine), ctx)
        val opened = KeyWrap.unwrapBundle(sealed, mine, ctx)
        assertArrayEquals(bundle.contentKey, opened.contentKey)
        assertArrayEquals(bundle.fullSha256, opened.fullSha256)
        assertArrayEquals(bundle.previewSha256, opened.previewSha256)
        assertThrows(GeneralSecurityException::class.java) { KeyWrap.unwrapBundle(sealed, other, ctx) }
    }

    @Test fun badLengthIsRejected() {
        assertThrows(GeneralSecurityException::class.java) { KeyBundle.decode(ByteArray(KeyBundle.BYTES - 1)) }
        assertThrows(IllegalArgumentException::class.java) { KeyBundle(ByteArray(31), ByteArray(32), ByteArray(32)) }
    }
}
