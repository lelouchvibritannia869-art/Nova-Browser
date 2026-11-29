package com.nova.browser

import android.view.View
import android.view.ViewGroup
import android.widget.AutoCompleteTextView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MainActivitySmokeTest {
    @Test
    fun mainActivityLaunchesWithAddressBarAndGoAction() {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                val root = activity.window.decorView
                assertNotNull(findAddressBar(root))
                assertTrue("Go action should be visible", containsText(root, "Go"))
            }
        }
    }

    private fun findAddressBar(view: View): AutoCompleteTextView? {
        if (view is AutoCompleteTextView) return view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findAddressBar(view.getChildAt(index))?.let { return it }
            }
        }
        return null
    }

    private fun containsText(view: View, expected: String): Boolean {
        if (view is TextView && view.text?.toString() == expected) return true
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                if (containsText(view.getChildAt(index), expected)) return true
            }
        }
        return false
    }
}
