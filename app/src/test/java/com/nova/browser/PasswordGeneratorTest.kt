package com.nova.browser

import com.nova.browser.data.PasswordGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordGeneratorTest {
    @Test fun generatedPasswordHasRequestedLengthAndAllCharacterClasses() {
        repeat(100) {
            val password = PasswordGenerator.generate(24)
            assertEquals(24, password.length)
            assertTrue(password.any(Char::isLowerCase))
            assertTrue(password.any(Char::isUpperCase))
            assertTrue(password.any(Char::isDigit))
            assertTrue(password.any { !it.isLetterOrDigit() })
        }
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsWeakLengths() { PasswordGenerator.generate(8) }
}
