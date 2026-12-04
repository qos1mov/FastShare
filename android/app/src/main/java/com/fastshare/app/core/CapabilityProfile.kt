package com.fastshare.app.core

/**
 * Whether this device can run Hand Transfer Mode, and how well.
 *
 * Gallery and transfer never depend on this: an UNSUPPORTED device still sends and
 * receives photos, it only loses the camera gesture. The decision is a pure function of
 * measured facts, so it is unit-tested without an Android device.
 */
enum class HandModeSupport {
    /** Full pipeline: GPU-capable tier, enough RAM, front camera, model initialised. */
    SUPPORTED,

    /** Runs, but on the CPU delegate at a lower resolution: low RAM or 32-bit ABI. */
    DEGRADED,

    /** Hand Mode is hidden or labelled unavailable. */
    UNSUPPORTED,
}

/** Reasons a device cannot run the camera gesture, reported honestly in the UI. */
enum class UnsupportedReason {
    NONE,
    API_TOO_OLD,
    NO_FRONT_CAMERA,
    NOT_ENOUGH_MEMORY,
    ABI_UNSUPPORTED,
    MODEL_UNAVAILABLE,
}

/** Facts measured on the device; every field comes from a real API, never guessed. */
data class DeviceFacts(
    val sdkInt: Int,
    val supportedAbis: List<String>,
    val totalRamBytes: Long,
    val hasFrontCamera: Boolean,
    val modelAvailable: Boolean,
)

data class CapabilityProfile(
    val support: HandModeSupport,
    val reason: UnsupportedReason,
) {
    val handModeAvailable: Boolean get() = support != HandModeSupport.UNSUPPORTED

    /** Degraded devices run the CPU delegate; MediaPipe GPU delegate is only for SUPPORTED. */
    val useCpuDelegate: Boolean get() = support == HandModeSupport.DEGRADED

    companion object {
        /** MediaPipe tasks-vision 1.2.3 requires API 24; the app's minSdk is 26. */
        const val MIN_SDK_FOR_HAND_MODE = 26

        /** Below this the landmarker and a camera preview do not fit comfortably. */
        const val MIN_RAM_BYTES = 1_500_000_000L

        /** Enough headroom for the GPU path and full-resolution analysis. */
        const val COMFORTABLE_RAM_BYTES = 3_000_000_000L

        /** ABIs the bundled libmediapipe_tasks_jni.so ships for. */
        val SUPPORTED_ABIS = setOf("arm64-v8a", "armeabi-v7a", "x86", "x86_64")

        /** 64-bit ABIs get the full pipeline; 32-bit runs degraded. */
        val FULL_TIER_ABIS = setOf("arm64-v8a", "x86_64")

        fun of(facts: DeviceFacts): CapabilityProfile {
            if (facts.sdkInt < MIN_SDK_FOR_HAND_MODE) {
                return CapabilityProfile(HandModeSupport.UNSUPPORTED, UnsupportedReason.API_TOO_OLD)
            }
            if (!facts.hasFrontCamera) {
                return CapabilityProfile(HandModeSupport.UNSUPPORTED, UnsupportedReason.NO_FRONT_CAMERA)
            }
            if (facts.supportedAbis.none { it in SUPPORTED_ABIS }) {
                return CapabilityProfile(HandModeSupport.UNSUPPORTED, UnsupportedReason.ABI_UNSUPPORTED)
            }
            if (!facts.modelAvailable) {
                return CapabilityProfile(HandModeSupport.UNSUPPORTED, UnsupportedReason.MODEL_UNAVAILABLE)
            }
            if (facts.totalRamBytes in 1 until MIN_RAM_BYTES) {
                return CapabilityProfile(HandModeSupport.UNSUPPORTED, UnsupportedReason.NOT_ENOUGH_MEMORY)
            }
            val sixtyFourBit = facts.supportedAbis.any { it in FULL_TIER_ABIS }
            val roomy = facts.totalRamBytes <= 0L || facts.totalRamBytes >= COMFORTABLE_RAM_BYTES
            return if (sixtyFourBit && roomy) {
                CapabilityProfile(HandModeSupport.SUPPORTED, UnsupportedReason.NONE)
            } else {
                CapabilityProfile(HandModeSupport.DEGRADED, UnsupportedReason.NONE)
            }
        }
    }
}
