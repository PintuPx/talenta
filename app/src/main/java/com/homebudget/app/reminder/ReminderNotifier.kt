package com.homebudget.app.reminder

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.service.notification.StatusBarNotification
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.homebudget.app.R
import com.homebudget.app.data.repository.ReminderNotice
import com.homebudget.app.ui.common.RepeatingName
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Clock
import java.time.LocalDate
import javax.inject.Inject

/** A visible reminder. [asPrivate]: it was shown with the general words only. */
data class ShownReminder(val ruleId: Long, val cycle: Int, val asPrivate: Boolean)

/** Shows and removes the reminder notifications, one per item: its due reminder replaces its bill reminder. */
interface ReminderNotifier {
    /** Notifications are on for the app and the channel is not blocked. */
    fun canNotify(): Boolean

    fun show(notices: List<ReminderNotice>)

    /** Removes the shown reminders for which [stillApplies] is false, and counts the rest again. */
    suspend fun removeOutdated(stillApplies: suspend (ShownReminder) -> Boolean)

    /**
     * [removeOutdated], and silently rewrites a kept reminder shown with its name when [current] gives another name,
     * type, due date, bill date or kind than it was posted with.
     */
    suspend fun bringUpToDate(
        stillApplies: suspend (ShownReminder) -> Boolean,
        current: suspend (ShownReminder) -> ReminderNotice?,
    ) = removeOutdated(stillApplies)

    fun removeAll()
}

/** A summary is shown only while two or more reminders are visible. */
class SystemReminderNotifier @Inject constructor(
    @ApplicationContext private val context: Context,
    private val clock: Clock,
) : ReminderNotifier {
    private val manager = NotificationManagerCompat.from(context)
    private val system = context.getSystemService(NotificationManager::class.java)

    override fun canNotify(): Boolean {
        ensureChannel()
        return permitted() && manager.areNotificationsEnabled() &&
            system.getNotificationChannel(CHANNEL_ID)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    override fun show(notices: List<ReminderNotice>) {
        if (notices.isEmpty() || !canNotify()) return
        val today = LocalDate.now(clock)
        val added = notices.associateBy { tag(it) }
        val others = entries().filter { it.tag !in added }
        val count = others.size + added.size
        val group = count >= 2
        added.forEach { (tag, notice) -> post(tag, ENTRY_ID, entry(tag, notice, today, group)) }
        if (group) {
            others.filter { it.notification.group != GROUP }.forEach { regroup(it, GROUP) }
            postSummary(count)
        } else {
            dropSummary(alone = null)
        }
    }

    override suspend fun removeOutdated(stillApplies: suspend (ShownReminder) -> Boolean) =
        bringUpToDate(stillApplies) { null }

    override suspend fun bringUpToDate(
        stillApplies: suspend (ShownReminder) -> Boolean,
        current: suspend (ShownReminder) -> ReminderNotice?,
    ) {
        val (applying, gone) = entries().partition { shown ->
            val reminder = parse(shown.tag)
            reminder != null && stillApplies(reminder)
        }
        val changed = mutableMapOf<String, ReminderNotice>()
        for (shown in applying) {
            val reminder = parse(shown.tag)?.takeUnless { it.asPrivate } ?: continue
            val notice = current(reminder)?.takeUnless { it.isPrivate } ?: continue
            if (facts(notice) != shown.notification.extras.getString(EXTRA_FACTS)) changed[shown.tag] = notice
        }
        gone.forEach { manager.cancel(it.tag, ENTRY_ID) }
        // Read again: one dismissed in the meantime must not come back.
        val visible = entries().mapTo(HashSet()) { it.tag }
        val keep = applying.filter { it.tag in visible }
        val grouped = keep.size >= 2
        val today = LocalDate.now(clock)
        // One post for each, so that new words and a new group don't undo each other.
        keep.forEach { shown ->
            val notice = changed[shown.tag]
            if (notice != null) {
                post(shown.tag, ENTRY_ID, entry(shown.tag, notice, today, grouped, replaces = shown.notification))
            } else if (grouped && shown.notification.group != GROUP) {
                regroup(shown, GROUP)
            }
        }
        if (grouped) {
            postSummary(keep.size)
        } else {
            dropSummary(alone = keep.singleOrNull()?.takeIf { it.tag !in changed })
        }
    }

    override fun removeAll() {
        entries().forEach { manager.cancel(it.tag, ENTRY_ID) }
        manager.cancel(SUMMARY_TAG, SUMMARY_ID)
    }

    private fun permitted(): Boolean = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
        PackageManager.PERMISSION_GRANTED

    private fun ensureChannel() {
        if (system.getNotificationChannel(CHANNEL_ID) != null) return
        system.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, ReminderTexts.CHANNEL, NotificationManager.IMPORTANCE_DEFAULT),
        )
    }

    private fun entries(): List<StatusBarNotification> =
        system.activeNotifications.filter { it.id == ENTRY_ID && it.tag?.startsWith(TAG_PREFIX) == true }

    private fun post(tag: String, id: Int, notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return
        manager.notify(tag, id, notification)
    }

    /** [replaces]: the shown notification this one rewrites, without a sound and at its old time. */
    private fun entry(
        tag: String,
        notice: ReminderNotice,
        today: LocalDate,
        grouped: Boolean,
        replaces: Notification? = null,
    ): Notification {
        val tap = if (notice.isPrivate) {
            ReminderIntents.pending(context, unique = null)
        } else {
            ReminderIntents.pending(context, tag, notice.ruleId, notice.cycle)
        }
        val text = ReminderTexts.text(notice, today)
        val builder = builder(text)
            .setContentIntent(tap)
            .setAutoCancel(true)
            .setGroup(GROUP.takeIf { grouped })
        // A private entry keeps nothing that comes from its name.
        if (!notice.isPrivate) builder.addExtras(Bundle().apply { putString(EXTRA_FACTS, facts(notice)) })
        if (replaces != null) builder.setOnlyAlertOnce(true).setWhen(replaces.`when`)
        return builder.build()
    }

    /** What the words of a reminder are about, without what only moves with today. */
    private fun facts(notice: ReminderNotice): String = listOf(
        notice.kind,
        notice.type,
        notice.due,
        notice.billDate,
        RepeatingName.of(notice.payee, notice.note, notice.categoryName),
    ).joinToString("|")

    /** [text] for the unlocked phone; the locked one shows the general words. */
    private fun builder(text: String, publicText: String = ReminderTexts.GENERAL): NotificationCompat.Builder =
        plain(text)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(plain(publicText).build())

    private fun plain(text: String): NotificationCompat.Builder =
        NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_wallet)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setCategory(NotificationCompat.CATEGORY_REMINDER)

    private fun postSummary(count: Int) {
        val text = ReminderTexts.several(count)
        post(
            SUMMARY_TAG,
            SUMMARY_ID,
            builder(text, publicText = text)
                .setContentIntent(ReminderIntents.pending(context, unique = null))
                .setGroup(GROUP)
                .setGroupSummary(true)
                .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
                .setOnlyAlertOnce(true)
                .setAutoCancel(true)
                .build(),
        )
    }

    /** Removing a summary also removes the entries of its group, so the one left alone leaves the group first. */
    private fun dropSummary(alone: StatusBarNotification?) {
        if (system.activeNotifications.none { it.tag == SUMMARY_TAG && it.id == SUMMARY_ID }) return
        if (alone != null) regroup(alone, null)
        manager.cancel(SUMMARY_TAG, SUMMARY_ID)
    }

    private fun regroup(shown: StatusBarNotification, group: String?) {
        val notification = Notification.Builder.recoverBuilder(context, shown.notification)
            .setGroup(group)
            .setOnlyAlertOnce(true)
            .build()
        post(shown.tag, shown.id, notification)
    }

    private fun tag(notice: ReminderNotice) =
        "$TAG_PREFIX${notice.ruleId}:${notice.cycle}:${if (notice.isPrivate) PRIVATE else SHARED}"

    private fun parse(tag: String): ShownReminder? {
        val parts = tag.removePrefix(TAG_PREFIX).split(':')
        val ruleId = parts.getOrNull(0)?.toLongOrNull() ?: return null
        val cycle = parts.getOrNull(1)?.toIntOrNull() ?: return null
        return ShownReminder(ruleId, cycle, asPrivate = parts.getOrNull(2) == PRIVATE)
    }

    companion object {
        const val CHANNEL_ID = "repeating_entries"
        const val GROUP = "com.homebudget.app.reminder.REPEATING"
        const val TAG_PREFIX = "reminder:"
        const val SUMMARY_TAG = "reminder-summary"
        const val EXTRA_FACTS = "com.homebudget.app.reminder.FACTS"
        const val ENTRY_ID = 1
        private const val SHARED = "s"
        private const val PRIVATE = "p"
        const val SUMMARY_ID = 2
    }
}
