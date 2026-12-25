package com.homebudget.app.reminder

import com.homebudget.app.data.repository.ReminderNotice
import com.homebudget.app.domain.model.TransactionType
import com.homebudget.app.domain.recurring.ReminderKind
import com.homebudget.app.ui.common.RepeatingName
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The words of the reminder notifications. No amount appears in any of them. Pure, JVM-tested. */
object ReminderTexts {
    const val CHANNEL = "Repeating entries"

    /** Shown on a locked phone, and everywhere for a private entry. */
    const val GENERAL = "A repeating entry is coming up"

    private val DAY = DateTimeFormatter.ofPattern("EEE, d MMM", Locale.ENGLISH)

    fun several(count: Int): String = "$count repeating entries"

    fun text(notice: ReminderNotice, today: LocalDate): String {
        if (notice.isPrivate) return GENERAL
        val name = RepeatingName.of(notice.payee, notice.note, notice.categoryName)
        val due = DAY.format(notice.due)
        // Income is expected or late, never due.
        if (notice.type == TransactionType.INCOME) {
            return if (notice.overdue) "$name is late. It was expected $due" else "$name is expected $due"
        }
        val bill = notice.billDate?.takeIf { notice.kind == ReminderKind.BILL_DATE && !it.isBefore(today) }
        return when {
            notice.overdue -> "$name is overdue. It was due $due"
            notice.addsOnOpen -> "$name. Due today. Talenta adds it when you open the app."
            bill != null -> "$name: bill expected ${DAY.format(bill)}"
            notice.due == today -> "$name is due today"
            else -> "$name is due $due"
        }
    }
}
