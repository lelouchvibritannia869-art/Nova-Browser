package com.nova.browser

import android.widget.AutoCompleteTextView
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.onView
import androidx.test.espresso.action.ViewActions.replaceText
import androidx.test.espresso.assertion.ViewAssertions.matches
import androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom
import androidx.test.espresso.matcher.ViewMatchers.isDisplayed
import androidx.test.espresso.matcher.ViewMatchers.withHint
import androidx.test.espresso.matcher.ViewMatchers.withText
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.hamcrest.Matchers.allOf
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AddressBarEspressoTest {
    @Test
    fun addressBarAcceptsText() {
        ActivityScenario.launch(MainActivity::class.java).use {
            val addressBar =
                onView(
                    allOf(
                        isAssignableFrom(AutoCompleteTextView::class.java),
                        withHint("Search or enter address"),
                    ),
                )
            addressBar.check(matches(isDisplayed()))
            addressBar.perform(replaceText("nova"))
            addressBar.check(matches(withText("nova")))
        }
    }
}
