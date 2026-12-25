package com.homebudget.app.domain.bugreport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BugReportFormatterTest {
    private val info = DeviceInfo("0.3.0", 30L, "14", 34, "Google", "Pixel 8")
    private val draft = BugReportDraft(
        id = "a", whatHappened = "Tapping Save does nothing", steps = "1. Open\n2. Tap Save", expected = "It saves",
        includeCrashReport = false,
    )

    @Test
    fun exactTextForOneSample() {
        val expected = """
            What happened
            Tapping Save does nothing

            Steps
            1. Open
            2. Tap Save

            Expected
            It saves

            Version: 0.3.0 · build 30
            Android: 14 (SDK 34)
            Phone: Google Pixel 8
        """.trimIndent()
        assertEquals(expected, BugReportFormatter.format(draft, info, null))
    }

    @Test
    fun crashTextOnlyWhenTickedAndPresent() {
        val crash = "Talenta crash report\nVersion: 0.3.0 · build 30"
        val ticked = draft.copy(includeCrashReport = true)
        assertTrue(BugReportFormatter.format(ticked, info, crash).endsWith("\n\nCrash report\n$crash"))
        assertFalse(BugReportFormatter.format(draft, info, crash).contains("Crash report"))
        assertFalse(BugReportFormatter.format(ticked, info, null).contains("Crash report"))
    }

    @Test
    fun fieldsAreTrimmedAndCapped() {
        val long = "x".repeat(BugReportFormatter.MAX_FIELD + 100)
        val out = BugReportFormatter.format(draft.copy(whatHappened = "  hello  \n", steps = long), info, null)
        assertTrue(out.startsWith("What happened\nhello\n\nSteps\n"))
        assertTrue(out.contains("x".repeat(BugReportFormatter.MAX_FIELD) + "\n"))
        assertFalse(out.contains("x".repeat(BugReportFormatter.MAX_FIELD + 1)))
    }

    @Test
    fun blankFieldShowsNotGiven() {
        val out = BugReportFormatter.format(draft.copy(steps = "  "), info, null)
        assertTrue(out.contains("Steps\n(not given)\n"))
    }

    @Test
    fun subjectHasVersion() {
        assertEquals("Talenta 0.3.0 bug report", BugReportFormatter.subject(info))
    }

    @Test
    fun emptyWhenAllThreeFieldsBlank() {
        assertTrue(BugReportFormatter.isEmpty(BugReportDraft(whatHappened = " ", steps = "\n", expected = "")))
        assertFalse(BugReportFormatter.isEmpty(draft.copy(whatHappened = "", steps = "", expected = "x")))
    }
}
