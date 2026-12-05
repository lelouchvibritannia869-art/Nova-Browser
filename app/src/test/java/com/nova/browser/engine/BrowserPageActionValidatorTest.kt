package com.nova.browser.engine
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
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
    @Test fun scrollIsBoundedAndDirectional() {
        assertNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.SCROLL,direction="down",pixels=800)))
        assertNotNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.SCROLL,direction="left",pixels=800)))
        assertNotNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.SCROLL,direction="down",pixels=5_000)))
    }
    @Test fun formSubmissionRequiresAnExplicitSelector() {
        assertNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.SUBMIT_FORM,selector="form#checkout")))
        assertNotNull(BrowserPageActionValidator.validate(BrowserPageAction(BrowserPageActionType.SUBMIT_FORM)))
    }
}
