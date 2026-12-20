package com.nova.browser.engine
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertNull
import org.junit.Test
import org.json.JSONObject
class BrowserPageActionValidatorTest {
    @Test fun clickRequiresExactlyOneTarget() {
        assertNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.CLICK,selector="button#continue")))
        assertNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.CLICK,targetText="Continue")))
        assertNotNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.CLICK,selector="button",targetText="Continue")))
        assertNotNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.CLICK)))
    }
    @Test fun typingCanTargetBySelectorOrVisibleLabel() {
        assertNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.TYPE_TEXT,selector="input[name=q]",text="Nova")))
        assertNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.TYPE_TEXT,fieldLabel="Search",text="Nova")))
        assertNotNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.TYPE_TEXT,selector="input",fieldLabel="Search",text="Nova")))
        assertNotNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.TYPE_TEXT,text="Nova")))
    }
    @Test fun typingRequiresBoundedTextAndTarget() {
        assertNotNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.TYPE_TEXT,selector=" ",text="Nova")))
        assertNotNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.TYPE_TEXT,selector="input",text="x".repeat(2_001))))
        assertNotNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.TYPE_TEXT,fieldLabel="x".repeat(161),text="Nova")))
    }
    @Test fun blankSelectorNormalizesToLabelTarget() {
        val action = BrowserPageAction(
            BrowserPageActionType.TYPE_TEXT, selector = "   ", fieldLabel = "Email", text = "hello@example.com"
        )
        assertNull(action.normalized().selector)
        assertNull(BrowserPageActionValidator.validate(action))
    }

    @Test fun nativeSubmitGuardRequiresFormAssociation() {
        val script = BrowserPageActionScripts.build(
            BrowserPageAction(BrowserPageActionType.CLICK, targetText = "Menu")
        )
        assertTrue(script.contains("Boolean(el.form)"))
        assertTrue(script.contains("Form submission requires the separately approved SUBMIT_FORM action."))
    }

    @Test fun parseResultAcceptsCefriumJsonStringLiteral() {
        val raw = JSONObject.quote("""{"succeeded":true,"message":"Clicked","details":{}}""")
        val result = BrowserPageActionScripts.parseResult(raw)
        assertTrue(result.succeeded)
        assertEquals("Clicked", result.message)
    }

    @Test fun missingPageActionAcknowledgementIsMarkedUnknown() {
        val result = BrowserPageActionScripts.parseResult(null)
        assertNotNull(result.details["outcome"])
        assertEquals("unknown", result.details["outcome"])
    }
    @Test fun scrollIsBoundedAndDirectional() {
        assertNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.SCROLL,direction="down",pixels=800)))
        assertNotNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.SCROLL,direction="left",pixels=800)))
        assertNotNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.SCROLL,direction="down",pixels=5_000)))
    }
    @Test fun scrollToTopAndBottomAreAllowed() {
        assertNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.SCROLL,direction="top")))
        assertNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.SCROLL,direction="bottom")))
    }
    @Test fun scrollToElementRequiresOneBoundedTarget() {
        assertNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.SCROLL_TO_ELEMENT, selector="main h2")))
        assertNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.SCROLL_TO_ELEMENT, targetText="Pricing")))
        assertNotNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.SCROLL_TO_ELEMENT)))
        assertNotNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.SCROLL_TO_ELEMENT, selector="h2", targetText="Pricing")))
    }
    @Test fun scrollToElementOnlyScrollsAndNeverActivatesTarget() {
        val script = BrowserPageActionScripts.build(BrowserPageAction(BrowserPageActionType.SCROLL_TO_ELEMENT, targetText="Pricing"))
        assertTrue(script.contains("scrollIntoView"))
        assertTrue(script.contains("The target matches multiple visible elements."))
        assertTrue(!script.contains("candidates[0].click"))
    }
    @Test fun scrollToTopAndBottomUseNativeViewportCommands() {
        val top = BrowserPageActionScripts.build(BrowserPageAction(BrowserPageActionType.SCROLL, direction="top"))
        val bottom = BrowserPageActionScripts.build(BrowserPageAction(BrowserPageActionType.SCROLL, direction="bottom"))
        assertTrue(top.contains("window.scrollTo({top:0"))
        assertTrue(bottom.contains("window.scrollTo({top:Math.max"))
    }
    @Test fun formSubmissionRequiresAnExplicitSelector() {
        assertNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.SUBMIT_FORM,selector="form#checkout")))
        assertNotNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.SUBMIT_FORM)))
    }
}
