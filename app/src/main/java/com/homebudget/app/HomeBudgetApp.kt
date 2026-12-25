package com.homebudget.app

import android.app.Application
import com.homebudget.app.crash.CrashReporter
import com.homebudget.app.data.repository.DataMaintenanceRepository
import com.homebudget.app.data.repository.ReminderRepository
import com.homebudget.app.di.ApplicationScope
import com.homebudget.app.reminder.ReminderRunner
import com.homebudget.app.reminder.watchReminders
import com.homebudget.app.ui.common.OwnPickerMarker
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import javax.inject.Inject

@HiltAndroidApp
class HomeBudgetApp : Application() {
    @Inject lateinit var ownPickerMarker: OwnPickerMarker

    @Inject lateinit var reminders: ReminderRunner

    @Inject lateinit var reminderRepository: ReminderRepository

    @Inject lateinit var maintenance: DataMaintenanceRepository

    @Inject @field:ApplicationScope lateinit var appScope: CoroutineScope

    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong())
        ownPickerMarker.watchScreenOff(this)
        appScope.watchReminders(
            changes = reminderRepository.observeChanges(),
            replacements = maintenance.dataReplacements,
            refresh = reminders::refresh,
            replaced = reminders::onDataReplaced,
        )
    }
}
