package com.fastshare.app.drop

import com.fastshare.app.network.PeerDevice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ReceiverChoiceTest {
    private fun peer(id: String, online: Boolean = true) = PeerDevice(id, "Phone $id", "android", online)

    @Test
    fun noPairedPhoneMeansNoReceiver() {
        assertNull(ReceiverChoice.resolve(emptyList(), null))
    }

    @Test
    fun theOnlyPairedPhoneIsTheReceiver() {
        assertEquals("a", ReceiverChoice.resolve(listOf(peer("a", online = false)), null))
    }

    @Test
    fun twoPairedPhonesNeedAnExplicitChoiceEvenWhenOnlyOneIsOnline() {
        assertNull(ReceiverChoice.resolve(listOf(peer("a", online = false), peer("b")), null))
    }

    @Test
    fun theChosenPhoneWins() {
        assertEquals("a", ReceiverChoice.resolve(listOf(peer("a", online = false), peer("b")), "a"))
    }

    @Test
    fun aChosenPhoneThatIsNoLongerPairedNeverFallsBackToAnother() {
        assertNull(ReceiverChoice.resolve(listOf(peer("b")), "a"))
    }
}
