package com.nova.browser

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.nova.browser.engine.TabMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AutofillPageContextInstrumentedTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Before fun clearBefore() { AutofillPageContext.clear(context) }
    @After fun clearAfter() { AutofillPageContext.clear(context) }

    @Test fun publishesOnlyActiveNormalHttpsOrigin() {
        AutofillPageContext.update(context, "https://example.com/login?token=not-stored", TabMode.NORMAL)
        assertEquals("https://example.com", AutofillPageContext.resolve(context, "example.com"))

        AutofillPageContext.update(context, "https://example.com/login", TabMode.PRIVATE)
        assertNull(AutofillPageContext.resolve(context, "example.com"))

        AutofillPageContext.update(context, "https://example.com/login", TabMode.GUEST)
        assertNull(AutofillPageContext.resolve(context, "example.com"))

        AutofillPageContext.update(context, "http://example.com/login", TabMode.NORMAL)
        assertNull(AutofillPageContext.resolve(context, "example.com"))
    }

    @Test fun clearRemovesThePublishedOrigin() {
        AutofillPageContext.update(context, "https://example.com", TabMode.NORMAL)
        AutofillPageContext.clear(context)
        assertNull(AutofillPageContext.resolve(context, "example.com"))
    }
}
