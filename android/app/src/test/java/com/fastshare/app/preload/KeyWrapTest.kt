package com.fastshare.app.preload

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.security.GeneralSecurityException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class KeyWrapTest {
    private val receiverB = KeyWrap.newKeyPair()
    private val receiverC = KeyWrap.newKeyPair()
    private val contentKey = ContentCipher.newKey()
    private val contextB = KeyWrap.context("p1", "B")

    @Test
    fun theChosenReceiverUnwrapsTheKey() {
        val wrapped = KeyWrap.wrap(contentKey, KeyWrap.publicKey(receiverB), contextB)
        assertArrayEquals(contentKey, KeyWrap.unwrap(wrapped, receiverB, contextB))
    }

    @Test
    fun anotherReceiverCannotUnwrap() {
        val wrapped = KeyWrap.wrap(contentKey, KeyWrap.publicKey(receiverB), contextB)
        assertThrows(GeneralSecurityException::class.java) { KeyWrap.unwrap(wrapped, receiverC, contextB) }
    }

    @Test
    fun aKeyWrappedForOnePreloadOrDeviceDoesNotOpenAnother() {
        val wrapped = KeyWrap.wrap(contentKey, KeyWrap.publicKey(receiverB), contextB)
        assertThrows(GeneralSecurityException::class.java) {
            KeyWrap.unwrap(wrapped, receiverB, KeyWrap.context("p2", "B"))
        }
        assertThrows(GeneralSecurityException::class.java) {
            KeyWrap.unwrap(wrapped, receiverB, KeyWrap.context("p1", "C"))
        }
    }

    @Test
    fun whatTheServerHoldsCannotOpenThePhoto() {
        // The server sees the ciphertext, the wrapped key and public keys, never a private key.
        val photo = ByteArray(1000) { it.toByte() }
        val sealed = ByteArrayOutputStream()
        ContentCipher.encrypt(contentKey, ByteArrayInputStream(photo), sealed, 256)
        val wrapped = KeyWrap.wrap(contentKey, KeyWrap.publicKey(receiverB), contextB)
        for (guess in listOf(wrapped.copyOf(32), KeyWrap.publicKey(receiverB).copyOf(32))) {
            assertThrows(GeneralSecurityException::class.java) {
                ContentCipher.decrypt(guess, ByteArrayInputStream(sealed.toByteArray()), ByteArrayOutputStream())
            }
        }
        val key = KeyWrap.unwrap(wrapped, receiverB, contextB)
        val out = ByteArrayOutputStream()
        ContentCipher.decrypt(key, ByteArrayInputStream(sealed.toByteArray()), out)
        assertArrayEquals(photo, out.toByteArray())
    }
}
