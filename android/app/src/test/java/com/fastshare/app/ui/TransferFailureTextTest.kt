package com.fastshare.app.ui

import com.fastshare.app.transfer.TransferFailure
import org.junit.Assert.assertEquals
import org.junit.Test

class TransferFailureTextTest {
    @Test
    fun everyKindHasItsOwnMessage() {
        val ids = TransferFailure.entries.map { it.messageRes() }
        assertEquals(TransferFailure.entries.size, ids.toSet().size)
    }
}
