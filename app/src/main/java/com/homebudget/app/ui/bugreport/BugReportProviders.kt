package com.homebudget.app.ui.bugreport

import android.content.Context
import android.os.Build
import com.homebudget.app.BuildConfig
import com.homebudget.app.crash.CrashReporter
import com.homebudget.app.domain.bugreport.DeviceInfo
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject

/** The privacy-filtered text of the last crash, if there is one. */
interface CrashReportProvider {
    fun pending(): String?

    /** Deletes the saved crash text. */
    fun clear()
}

/** Facts about the app and the phone. */
interface DeviceInfoProvider {
    fun info(): DeviceInfo
}

class AndroidCrashReportProvider @Inject constructor(@ApplicationContext private val context: Context) : CrashReportProvider {
    override fun pending(): String? = CrashReporter.pending(context)
    override fun clear() = CrashReporter.clear(context)
}

class AndroidDeviceInfoProvider @Inject constructor() : DeviceInfoProvider {
    override fun info() = DeviceInfo(
        appVersionName = BuildConfig.VERSION_NAME,
        appVersionCode = BuildConfig.VERSION_CODE.toLong(),
        androidRelease = Build.VERSION.RELEASE.orEmpty(),
        sdk = Build.VERSION.SDK_INT,
        manufacturer = Build.MANUFACTURER.orEmpty(),
        model = Build.MODEL.orEmpty(),
    )
}

@Module
@InstallIn(SingletonComponent::class)
abstract class BugReportModule {
    @Binds abstract fun crashReports(impl: AndroidCrashReportProvider): CrashReportProvider
    @Binds abstract fun deviceInfo(impl: AndroidDeviceInfoProvider): DeviceInfoProvider
}
