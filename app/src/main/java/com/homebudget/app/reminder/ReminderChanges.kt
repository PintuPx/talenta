package com.homebudget.app.reminder

/** What a screen that writes repeating rules needs from reminders; see [ReminderRunner]. */
interface ReminderChanges {
    /** Whether a reminder could be shown now. Read it again when the screen comes back: it can change outside the app. */
    fun notificationsOn(): Boolean

    /** Runs [write] after the reminders that were already due have been dealt with. Failures of [write] are passed on. */
    suspend fun <T> changingRules(write: suspend () -> T): T
}

/** For a form that is built without reminders. */
object NoReminders : ReminderChanges {
    override fun notificationsOn() = true
    override suspend fun <T> changingRules(write: suspend () -> T): T = write()
}
