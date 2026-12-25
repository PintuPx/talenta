package com.homebudget.app.ui.familymembers

import org.junit.Assert.assertEquals
import org.junit.Test

class MakeInactiveMessageTest {
    private val base = "Fake Person A stays on past entries and in reports, but isn't offered for new entries."

    @Test
    fun aTagHasItsOwnQuestion() {
        assertEquals(
            "Fake Tag won't be listed in Reports or offered for new entries while it's inactive. Past entries don't change.",
            makeInactiveTagMessage("Fake Tag"),
        )
    }

    @Test
    fun zeroRulesHasNoRepeatingSentence() {
        assertEquals(base, makeInactiveMessage("Fake Person A", 0))
    }

    @Test
    fun exactlyOneRuleUsesSingular() {
        assertEquals(
            base + "\n\nFake Person A is also on 1 repeating transaction and will be removed from it. Entries already added keep Fake Person A.",
            makeInactiveMessage("Fake Person A", 1),
        )
    }

    @Test
    fun moreThanOneRuleUsesPlural() {
        assertEquals(
            base + "\n\nFake Person A is also on 2 repeating transactions and will be removed from them. Entries already added keep Fake Person A.",
            makeInactiveMessage("Fake Person A", 2),
        )
    }
}
