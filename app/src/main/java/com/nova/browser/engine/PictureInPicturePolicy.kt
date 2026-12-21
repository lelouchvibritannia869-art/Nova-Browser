package com.nova.browser.engine

object PictureInPicturePolicy {
    fun canEnter(mode: TabMode?, mediaPlaying: Boolean): Boolean =
        mode == TabMode.NORMAL && mediaPlaying
}
