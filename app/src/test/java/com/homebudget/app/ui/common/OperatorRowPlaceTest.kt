package com.homebudget.app.ui.common

import com.homebudget.app.ui.common.OperatorRowPlace.ABOVE_KEYBOARD
import com.homebudget.app.ui.common.OperatorRowPlace.HIDDEN
import com.homebudget.app.ui.common.OperatorRowPlace.UNDER_FIELD
import org.junit.Assert.assertEquals
import org.junit.Test

class OperatorRowPlaceTest {

    private data class Case(val now: Int, val target: Int, val visible: Boolean, val wasShown: Boolean, val expected: OperatorRowPlace)

    @Test
    fun thePlaceFollowsTheKeyboardsBottomInset() {
        listOf(
            // Docked: open, opening (only the target is known yet) and closing while it still has height.
            Case(600, 600, visible = true, wasShown = true, ABOVE_KEYBOARD),
            Case(0, 600, visible = false, wasShown = false, ABOVE_KEYBOARD),
            Case(300, 0, visible = true, wasShown = true, ABOVE_KEYBOARD),
            Case(300, 0, visible = false, wasShown = true, ABOVE_KEYBOARD),
            // A docked keyboard that has just gone.
            Case(0, 0, visible = false, wasShown = true, HIDDEN),
            // Floating, split or side keyboard: shown, but no bottom inset.
            Case(0, 0, visible = true, wasShown = true, UNDER_FIELD),
            Case(0, 0, visible = true, wasShown = false, UNDER_FIELD),
            // Hardware keyboard: none ever shown.
            Case(0, 0, visible = false, wasShown = false, UNDER_FIELD),
        ).forEach { case ->
            assertEquals(case.toString(), case.expected, operatorRowPlace(case.now, case.target, case.visible, case.wasShown))
        }
    }
}
