package com.homebudget.app.reminder

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.homebudget.app.di.ApplicationScope
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject

/** Below the time Android gives a broadcast. */
internal const val RECEIVER_LIMIT_MILLIS = 8_000L

/**
 * Runs [work] after `onReceive` has returned and always calls [finish] within the limit. Work that takes longer goes on
 * for as long as Android keeps the process.
 */
internal fun runBroadcast(scope: CoroutineScope, finish: () -> Unit, work: suspend () -> Unit) {
    scope.launch {
        try {
            val job = scope.launch { work() }
            withTimeoutOrNull(RECEIVER_LIMIT_MILLIS) { job.join() }
        } finally {
            finish()
        }
    }
}

/** The wake-up for the next reminder. */
@AndroidEntryPoint
class ReminderAlarmReceiver : BroadcastReceiver() {
    @Inject lateinit var reminders: ReminderRunner

    @Inject @field:ApplicationScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        runBroadcast(scope, finish = { pending?.finish() }) { reminders.check() }
    }
}

/** A restart, an app update or a clock change: the alarm is set again and what is due now is shown. */
@AndroidEntryPoint
class ReminderSystemReceiver : BroadcastReceiver() {
    @Inject lateinit var reminders: ReminderRunner

    @Inject @field:ApplicationScope lateinit var scope: CoroutineScope

    override fun onReceive(context: Context, intent: Intent) {
        if (!handles(intent.action)) return
        val pending = goAsync()
        runBroadcast(scope, finish = { pending?.finish() }) { reminders.check() }
    }

    companion object {
        fun handles(action: String?): Boolean = action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED ||
            action == Intent.ACTION_TIME_CHANGED ||
            action == Intent.ACTION_TIMEZONE_CHANGED
    }
}
