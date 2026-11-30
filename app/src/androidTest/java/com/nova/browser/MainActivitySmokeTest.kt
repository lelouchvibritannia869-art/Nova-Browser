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
                assertTrue("Browser root should contain chrome and the renderer", browserRoot!!.childCount >= 2)

                val chrome = browserRoot.getChildAt(0) as? LinearLayout
                assertNotNull("Browser chrome should be present", chrome)
                val toolbar = chrome!!.getChildAt(0) as? LinearLayout
                assertNotNull("Navigation toolbar should be present", toolbar)

                val addressBar = (0 until toolbar!!.childCount)
                    .map { toolbar.getChildAt(it) }
                    .filterIsInstance<AutoCompleteTextView>()
                    .firstOrNull()
                assertNotNull("Address bar should be visible in the toolbar", addressBar)
                assertEquals("Search or enter address", addressBar!!.hint.toString())
            }
        }
    }
}
