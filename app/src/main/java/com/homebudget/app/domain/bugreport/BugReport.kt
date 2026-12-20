package com.homebudget.app.domain.bugreport

import com.homebudget.app.domain.AppVersionLabel
import kotlinx.serialization.Serializable

/** A bug report the user is writing or has saved. Only text the user typed; never app data. */
@Serializable
data class BugReportDraft(
    val id: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val whatHappened: String = "",
    val steps: String = "",
    val expected: String = "",
    val includeCrashReport: Boolean = false,
)

/** Facts about the app and the phone that help to find a bug. */
data class DeviceInfo(
    val appVersionName: String,
    val appVersionCode: Long,
    val androidRelease: String,
    val sdk: Int,
    val manufacturer: String,
    val model: String,
)

/** Builds the text that is previewed and shared. Its inputs are the only things that ever leave the app. */
object BugReportFormatter {
    const val MAX_FIELD = 4000
    const val MAX_SAVED = 50
    const val NOT_GIVEN = "(not given)"

    fun subject(info: DeviceInfo): String = "Talenta ${info.appVersionName} bug report"

    fun isEmpty(draft: BugReportDraft): Boolean =
        draft.whatHappened.isBlank() && draft.steps.isBlank() && draft.expected.isBlank()

    fun clean(text: String): String = text.trim().take(MAX_FIELD).trim()

    fun format(draft: BugReportDraft, info: DeviceInfo, crashText: String?): String = buildString {
        fun section(title: String, text: String) {
            appendLine(title)
            appendLine(clean(text).ifEmpty { NOT_GIVEN })
            appendLine()
        }
        section("What happened", draft.whatHappened)
        section("Steps", draft.steps)
        section("Expected", draft.expected)
        appendLine("Version: ${AppVersionLabel.short(info.appVersionName, info.appVersionCode)}")
        appendLine("Android: ${info.androidRelease} (SDK ${info.sdk})")
        append("Phone: ${info.manufacturer} ${info.model}")
        if (draft.includeCrashReport && crashText != null) {
            appendLine()
            appendLine()
            appendLine("Crash report")
            append(crashText.trim())
        }
    }
}
