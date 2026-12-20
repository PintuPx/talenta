package com.homebudget.app

import android.app.Application
import com.homebudget.app.crash.CrashReporter
import com.homebudget.app.ui.common.OwnPickerMarker
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class HomeBudgetApp : Application() {
    @Inject lateinit var ownPickerMarker: OwnPickerMarker

    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this, BuildConfig.VERSION_NAME, BuildConfig.VERSION_CODE.toLong())
        ownPickerMarker.watchScreenOff(this)
    }
}
