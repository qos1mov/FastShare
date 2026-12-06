package com.fastshare.app.drop

import com.fastshare.app.network.PeerDevice
import org.junit.Assert.assertEquals
import org.junit.Test

/** Every paired-phone count x every choice (none, each phone, a stale id) for [ReceiverChoice]. */
class ReceiverChoiceTableTest {
    @Test
    fun choiceRuleHoldsForEveryCombination() {
        for (count in 0..3) {
            val peers = (1..count).map { PeerDevice("d$it", "Phone $it", "android", it % 2 == 0) }
            val choices = listOf<String?>(null, "stale") + peers.map { it.deviceId }
            for (choice in choices) {
                val want = when {
                    choice == null -> if (count == 1) "d1" else null
                    peers.any { it.deviceId == choice } -> choice
                    else -> null
                }
                assertEquals("count=$count choice=$choice", want, ReceiverChoice.resolve(peers, choice))
            }
        }
    }
}
