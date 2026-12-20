package com.nova.browser

import android.view.ViewGroup
import android.widget.AutoCompleteTextView
import android.widget.LinearLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivitySmokeTest {
    @Test
    fun launchRendersBrowserChromeAndAddressBar() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val content = activity.findViewById<ViewGroup>(android.R.id.content)
                assertNotNull(content)
                assertTrue("Activity content should contain the browser root", content.childCount > 0)

                val browserRoot = content.getChildAt(0) as? LinearLayout
                assertNotNull("Browser root should be a vertical layout", browserRoot)
                assertTrue("Browser root should contain chrome, renderer, and toolbar", browserRoot!!.childCount >= 3)

                val chrome = browserRoot.getChildAt(0) as? LinearLayout
                assertNotNull("Browser chrome should be present", chrome)
                assertTrue("Browser chrome should contain the compact tab strip and address row", chrome!!.childCount >= 2)

                val addressBar = chrome.getChildAt(1) as? LinearLayout
                assertNotNull("Address row should be present in browser chrome", addressBar)
                val address = (0 until addressBar!!.childCount)
                    .map { addressBar.getChildAt(it) }
                    .filterIsInstance<AutoCompleteTextView>()
                    .firstOrNull()
                assertNotNull("Address field should be present in browser chrome", address)
                assertEquals("Search or enter address", address!!.hint.toString())

                val toolbar = browserRoot.getChildAt(2) as? LinearLayout
                assertNotNull("Navigation toolbar should be present below the renderer", toolbar)
                assertTrue("Navigation toolbar should expose its controls", toolbar!!.childCount >= 5)
            }
        }
    }
}
