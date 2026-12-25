package com.homebudget.app.reminder

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** How long the data must be quiet before the notifications and the alarm are brought up to date. */
internal const val REMINDER_QUIET_MILLIS = 500L

/**
 * Keeps notifications and alarm in step with the data for as long as the process lives. [refresh] shows nothing and
 * writes no data, so it can't cause another change. The first value of [replacements] is the state at start.
 */
@OptIn(FlowPreview::class)
internal fun CoroutineScope.watchReminders(
    changes: Flow<Unit>,
    replacements: Flow<Long>,
    refresh: suspend () -> Unit,
    replaced: suspend () -> Unit,
) {
    launch {
        changes.debounce(REMINDER_QUIET_MILLIS)
            // Data that can't be read must not end the app; the next start tries again.
            .catch { }
            .collect { refresh() }
    }
    launch { replacements.drop(1).collect { replaced() } }
}
