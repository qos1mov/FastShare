package com.fastshare.app.lan

import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.util.Locale

/** SHA-256 of a DER certificate as lowercase hex: the value a device publishes as its tls_pin. */
object LanPin {
    private val PIN = Regex("^[0-9a-f]{64}$")

    fun of(cert: X509Certificate): String = MessageDigest.getInstance("SHA-256")
        .digest(cert.encoded)
        .joinToString("") { String.format(Locale.ROOT, "%02x", it) }

    fun isValid(pin: String?): Boolean = pin != null && PIN.matches(pin)

    /** Constant-time compare; a malformed [expected] never matches. */
    fun same(actual: String, expected: String?): Boolean =
        expected != null && isValid(expected) && MessageDigest.isEqual(actual.toByteArray(), expected.toByteArray())
}
