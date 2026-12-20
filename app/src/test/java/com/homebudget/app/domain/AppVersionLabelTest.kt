package com.homebudget.app.domain

import org.junit.Assert.assertEquals
import org.junit.Test

class AppVersionLabelTest {
    @Test
    fun shortLabelNamesTheBuildNumber() {
        assertEquals("0.5.0 · build 9", AppVersionLabel.short("0.5.0", 9L))
    }

    @Test
    fun spokenLabelReadsAsASentence() {
        assertEquals("Version 0.5.0, build 9", AppVersionLabel.spoken("0.5.0", 9L))
    }
}
