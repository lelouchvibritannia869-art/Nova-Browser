package com.nova.browser.engine

internal object PictureInPicturePolicy {
    fun canEnter(mode: TabMode?, mediaPlaying: Boolean): Boolean {
        val blood = BloodPolicyRuntime.intOrNull {
            BloodPolicyNative.nativeCanEnterPip(mode == TabMode.NORMAL, mediaPlaying)
        }
        return when (blood) {
            0 -> false
            1 -> true
            else -> mode == TabMode.NORMAL && mediaPlaying
        }
    }
}
