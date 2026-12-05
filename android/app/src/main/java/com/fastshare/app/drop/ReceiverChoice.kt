package com.fastshare.app.drop

import com.fastshare.app.network.PeerDevice

/**
 * Which paired phone a held photo is bound to (audit B-1). The app never guesses between phones:
 * - the user's choice wins, and a choice that is no longer paired gives no receiver, never another phone;
 * - with no choice, only a single paired phone is used, and the UI shows its name.
 */
object ReceiverChoice {
    fun resolve(peers: List<PeerDevice>, chosenId: String?): String? {
        if (chosenId != null) return peers.firstOrNull { it.deviceId == chosenId }?.deviceId
        return peers.singleOrNull()?.deviceId
    }
}
