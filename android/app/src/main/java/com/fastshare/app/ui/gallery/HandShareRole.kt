package com.fastshare.app.ui.gallery

/** Which side of a hand drop this phone plays. Pure for tests. */
object HandShareRole {
    /** A picked photo makes this phone the sender, unless a paired phone is carrying a photo to it right now. */
    fun isSender(hasPicked: Boolean, peerCarrying: Boolean): Boolean = hasPicked && !peerCarrying
}
