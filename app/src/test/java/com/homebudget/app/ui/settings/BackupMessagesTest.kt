package com.homebudget.app.ui.settings

import com.homebudget.app.data.backup.ExportResult
import com.homebudget.app.data.backup.ImportSummary
import com.homebudget.app.domain.backup.BackupCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words of the backup messages (A9.1, D4.2, D4.4, Q13). */
class BackupMessagesTest {
    @Test
    fun sizesUseKilobytesBelowOneMegabyteAndMegabytesAbove() {
        assertEquals("1 KB", BackupMessages.formatSize(1))
        assertEquals("2 KB", BackupMessages.formatSize(1025))
        assertEquals("1 MB", BackupMessages.formatSize(1024L * 1024))
        assertEquals("1.5 MB", BackupMessages.formatSize(1536L * 1024))
        assertEquals("50 MB", BackupMessages.formatSize(50L * 1024 * 1024))
    }

    @Test
    fun theEstimateStatesItMayDiffer() {
        assertEquals(
            "Estimated backup size: 1.5 MB. The actual file size may differ.",
            BackupMessages.estimate(1536L * 1024),
        )
    }

    @Test
    fun overTheLimitSaysNothingWasSaved() {
        assertEquals(
            "Can't create this backup. It is over the size limit. Nothing was saved.",
            BackupMessages.tooLarge(),
        )
    }

    @Test
    fun aBackupAtOrBelowEightyPercentGetsNoNote() {
        val at80 = BackupCodec.MAX_BYTES / 5 * 4
        assertEquals("Backup saved (7 transactions)", BackupMessages.saved(ExportResult.Saved(7, at80)))
        assertEquals("Backup saved (7 transactions)", BackupMessages.saved(ExportResult.Saved(7, 1000)))
    }

    @Test
    fun aBackupAboveEightyPercentGetsTheNoteWithTheRoundedUpPercent() {
        val result = ExportResult.Saved(7, BackupCodec.MAX_BYTES / 5 * 4 + 1)
        assertEquals(
            "Backup saved (7 transactions). This backup is 81 % of the size limit. It may stop working when your data grows.",
            BackupMessages.saved(result),
        )
        assertTrue(BackupMessages.saved(ExportResult.Saved(1, BackupCodec.MAX_BYTES)).contains("100 %"))
    }

    @Test
    fun theUnpackedSizeSetsThePercentWhenItIsNearerItsLimit() {
        // The limits are 50 MB for the file and 200 MB unpacked; 180 MB unpacked is 90 % of 200 MB.
        val result = ExportResult.Saved(7, 1000, 180L * 1024 * 1024)
        assertEquals(
            "Backup saved (7 transactions). This backup is 90 % of the size limit. It may stop working when your data grows.",
            BackupMessages.saved(result),
        )
        // Exactly 80 % of the unpacked limit gets no note.
        assertEquals("Backup saved (7 transactions)", BackupMessages.saved(ExportResult.Saved(7, 1000, 160L * 1024 * 1024)))
    }

    @Test
    fun theRestoreMessageAddsTheRepeatingNoteOnlyForOlderFiles() {
        assertEquals("Restored 3 transactions, 2 accounts", BackupMessages.restored(ImportSummary(2, 4, 3)))
        val legacy = BackupMessages.restored(ImportSummary(2, 4, 3, legacyRules = true))
        assertEquals("Restored 3 transactions, 2 accounts. Repeating transactions now ask first.", legacy)
        assertFalse(BackupMessages.restored(ImportSummary(0, 0, 0)).contains("Repeating"))
    }
}
