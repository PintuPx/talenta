package com.homebudget.app.reminder

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.homebudget.app.MainActivity
import com.homebudget.app.ui.navigation.NavigationRequest
import com.homebudget.app.ui.navigation.NavigationRequests

/** What a tap on a reminder sends to [MainActivity], and how it is read. Opening writes nothing. */
object ReminderIntents {
    const val EXTRA_OPEN = "com.homebudget.app.reminder.OPEN"
    const val EXTRA_RULE_ID = "com.homebudget.app.reminder.RULE_ID"
    const val EXTRA_CYCLE = "com.homebudget.app.reminder.CYCLE"

    /** A tap that opens the calendar; with [ruleId] and [cycle] also the details of that item. */
    fun open(context: Context, ruleId: Long? = null, cycle: Int? = null): Intent =
        Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_OPEN, true)
            .apply {
                if (ruleId != null && cycle != null) putExtra(EXTRA_RULE_ID, ruleId).putExtra(EXTRA_CYCLE, cycle)
            }

    /**
     * [unique] tells the pending intents of different notifications apart (extras alone don't); null for those that
     * only open the calendar.
     */
    fun pending(context: Context, unique: String?, ruleId: Long? = null, cycle: Int? = null): PendingIntent {
        val intent = open(context, ruleId, cycle)
        if (unique != null) intent.data = Uri.fromParts("reminder", unique, null)
        return PendingIntent.getActivity(
            context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * Passes a tap on to the navigation; other intents are ignored, and so is one repeated from the recent apps list.
     * Any app can start [MainActivity], so the ids are checked and an unusable one opens the calendar.
     */
    fun handle(intent: Intent?, navigation: NavigationRequests) {
        if (intent == null || intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        // Extras written by another app may not be readable.
        val ids = runCatching {
            if (!intent.getBooleanExtra(EXTRA_OPEN, false)) return
            intent.getLongExtra(EXTRA_RULE_ID, -1L) to intent.getIntExtra(EXTRA_CYCLE, -1)
        }.getOrNull() ?: return
        val (ruleId, cycle) = ids
        if (ruleId > 0 && cycle >= 0) {
            navigation.openCycleWhenReady(ruleId, cycle)
        } else {
            navigation.openWhenReady(NavigationRequest.RepeatingCalendar)
        }
    }
}
