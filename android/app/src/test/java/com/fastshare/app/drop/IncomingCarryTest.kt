package com.fastshare.app.drop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IncomingCarryTest {
    private var now = 1_000L
    private val carry = IncomingCarry { now }

    @Test
    fun activeOnlyInsideTheWindow() {
        assertFalse(carry.activeAt(now))
        carry.mark(12_000)
        assertTrue(carry.activeAt(now + 11_999))
        assertFalse(carry.activeAt(now + 12_000))
    }

    @Test
    fun aShorterLaterSignalNeverShortensTheWindow() {
        carry.mark(12_000)
        now += 1_000
        carry.mark(2_000)
        assertEquals(13_000L, carry.deadline.value)
    }

    @Test
    fun windowIsBoundedAndClearEndsIt() {
        carry.mark(10_000_000)
        assertEquals(now + 60_000, carry.deadline.value)
        carry.mark(-5)
        carry.clear()
        assertFalse(carry.activeAt(now))
    }
}
