package com.homebudget.app.ui.common

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The amount field gives up focus when the keyboard goes away while it is focused, so the operator row goes too.
 * Robolectric cannot show or hide a real keyboard, so the decision is tested on its own.
 */
class AmountFieldKeyboardTest {
    @Test
    fun clearsFocusOnlyWhenTheKeyboardWasShownThenHiddenWhileFocused() {
        assertTrue(shouldClearFocusWhenKeyboardHides(keyboardWasShown = true, keyboardShown = false, focused = true))
        assertFalse(shouldClearFocusWhenKeyboardHides(keyboardWasShown = true, keyboardShown = true, focused = true))
        assertFalse(shouldClearFocusWhenKeyboardHides(keyboardWasShown = false, keyboardShown = false, focused = true))
        assertFalse(shouldClearFocusWhenKeyboardHides(keyboardWasShown = true, keyboardShown = false, focused = false))
        assertFalse(shouldClearFocusWhenKeyboardHides(keyboardWasShown = false, keyboardShown = true, focused = true))
    }
}
