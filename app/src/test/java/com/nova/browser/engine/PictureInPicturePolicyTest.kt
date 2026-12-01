package com.nova.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PictureInPicturePolicyTest {
    @Test
    fun normalTabsRequireActivePlayback() {
        assertTrue(PictureInPicturePolicy.canEnter(TabMode.NORMAL, true))
        assertFalse(PictureInPicturePolicy.canEnter(TabMode.NORMAL, false))
    }

    @Test
    fun privateAndGuestTabsNeverEnterPictureInPicture() {
        assertFalse(PictureInPicturePolicy.canEnter(TabMode.PRIVATE, true))
        assertFalse(PictureInPicturePolicy.canEnter(TabMode.GUEST, true))
        assertFalse(PictureInPicturePolicy.canEnter(null, true))
    }
}
