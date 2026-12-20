package com.homebudget.app.ui.settings

import com.homebudget.app.data.backup.ExportResult
import com.homebudget.app.data.backup.ImportSummary
import com.homebudget.app.domain.backup.BackupCodec
import java.util.Locale

/** The words of the backup messages (A9.1, D4.2, D4.4, Q13) in one place, so the screen and the tests agree. */
internal object BackupMessages {
    const val BUSY = "A backup job is still running. Try again when it finishes."

    private const val KB = 1024L
    private const val MB = 1024L * 1024L

    /** One size format for every message: whole KB below 1 MB, otherwise MB with one decimal (".0" left out). */
    fun formatSize(bytes: Long): String {
        if (bytes < MB) return "${maxOf(1L, (bytes + KB - 1) / KB)} KB"
        val tenths = Math.round(bytes * 10.0 / MB)
        return if (tenths % 10 == 0L) "${tenths / 10} MB" else String.format(Locale.ROOT, "%.1f MB", tenths / 10.0)
    }

    val limitText: String get() = formatSize(BackupCodec.MAX_BYTES.toLong())

    /** Shown before an export, only when the size could be worked out. */
    fun estimate(bytes: Long) = "Estimated backup size: ${formatSize(bytes)}. The actual file size may differ."

    /** The reason when the real backup is over the limit; nothing was written. */
    fun tooLarge() =
        "Can't create this backup. It is over the size limit ($limitText). Nothing was saved."

    /** Whole percent of the limit, rounded up so a value above 80 % never reads as 80. */
    fun percentOfLimit(sizeBytes: Int): Int =
        ((sizeBytes.toLong() * 100 + BackupCodec.MAX_BYTES - 1) / BackupCodec.MAX_BYTES).toInt()

    fun saved(result: ExportResult.Saved): String {
        val base = "Backup saved (${result.transactions} transactions)"
        return if (result.nearLimit) {
            "$base. This backup is ${percentOfLimit(result.sizeBytes)} % of the size limit. It may stop working when your data grows."
        } else {
            base
        }
    }

    fun restored(summary: ImportSummary): String {
        val base = "Restored ${summary.transactions} transactions, ${summary.accounts} accounts"
        return if (summary.legacyRules) "$base. Repeating transactions now ask first." else base
    }
}
