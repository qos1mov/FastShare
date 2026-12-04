package com.fastshare.app.ui.settings

import androidx.annotation.StringRes
import com.fastshare.app.R
import com.fastshare.app.core.CapabilityProfile
import com.fastshare.app.core.HandModeSupport
import com.fastshare.app.core.UnsupportedReason

/** The user-facing label for a capability decision; every tier and reason has its own text. */
@StringRes
fun CapabilityProfile.labelRes(): Int = when (support) {
    HandModeSupport.SUPPORTED -> R.string.capability_supported
    HandModeSupport.DEGRADED -> R.string.capability_degraded
    HandModeSupport.UNSUPPORTED -> when (reason) {
        UnsupportedReason.API_TOO_OLD -> R.string.capability_api_too_old
        UnsupportedReason.NO_FRONT_CAMERA -> R.string.capability_no_front_camera
        UnsupportedReason.NOT_ENOUGH_MEMORY -> R.string.capability_not_enough_memory
        UnsupportedReason.ABI_UNSUPPORTED -> R.string.capability_abi_unsupported
        UnsupportedReason.MODEL_UNAVAILABLE, UnsupportedReason.NONE -> R.string.capability_model_unavailable
    }
}
